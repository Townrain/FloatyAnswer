package com.floaty.gemini

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@SuppressLint("SetTextI18n") // The UI strings are intentionally hardcoded for this single-language helper.
class MainActivity : AppCompatActivity() {

    private lateinit var settings: SettingsStore

    private lateinit var apiKeyLayout: TextInputLayout
    private lateinit var apiKeyInput: TextInputEditText
    private lateinit var modelInput: TextInputEditText
    private lateinit var promptInput: TextInputEditText
    private lateinit var drawSwitch: MaterialSwitch
    private lateinit var overlayStatus: TextView
    private lateinit var notificationStatus: TextView
    private lateinit var serviceStatus: TextView
    private lateinit var startButton: MaterialButton
    private lateinit var stopButton: MaterialButton
    private lateinit var overlayButton: MaterialButton
    private lateinit var notificationButton: MaterialButton

    /** Set when the user pressed Start and we are walking them through the permissions. */
    private var startPending = false

    /** Set after the notification permission dialog has been shown once (survives recreation). */
    private var notificationAsked = false

    /** Guards onPause saving until the asynchronously loaded API key has been filled in. */
    private var settingsLoaded = false

    /** True when the saved API key could not be read; the stored value must not be overwritten. */
    private var apiKeyLoadFailed = false

    /** Whether the overlay-permission screen has been opened on behalf of the pending Start. */
    private var overlayRequested = false

    private val overlayPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            refreshStatus()
            if (!overlayRequested) return@registerForActivityResult
            overlayRequested = false
            if (startPending) {
                if (Settings.canDrawOverlays(this)) {
                    continueStartFlow()
                } else {
                    startPending = false
                    toast("Overlay permission is required to show the floating bubble.")
                }
            }
        }

    /** True after a first denial, when Android will no longer show the permission dialog. */
    private var notificationPermissionDeniedOnce = false

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            refreshStatus()
            if (!granted) {
                notificationPermissionDeniedOnce = true
                toast("Notifications denied: the service still runs, but its notification will be hidden. You can allow it later from Notification settings.")
            } else {
                notificationPermissionDeniedOnce = false
            }
            if (startPending) continueStartFlow()
        }

    private val screenCaptureLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            startPending = false
            val data = result.data
            if (result.resultCode == Activity.RESULT_OK && data != null) {
                ContextCompat.startForegroundService(
                    this,
                    OverlayService.startIntent(this, result.resultCode, data)
                )
                toast("Bubble started. Tap it to ask Gemini; long-press it to stop.")
                serviceStatus.postDelayed({ refreshStatus() }, 500)
                moveTaskToBack(true)
            } else {
                toast("Screen capture permission was denied.")
                refreshStatus()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        settings = SettingsStore(this)
        startPending = savedInstanceState?.getBoolean(STATE_START_PENDING) ?: false
        notificationAsked = savedInstanceState?.getBoolean(STATE_NOTIFICATION_ASKED) ?: false
        overlayRequested = savedInstanceState?.getBoolean(STATE_OVERLAY_REQUESTED) ?: false
        notificationPermissionDeniedOnce =
            savedInstanceState?.getBoolean(STATE_NOTIFICATION_DENIED_ONCE) ?: false
        setContentView(buildContent())
        loadSettings()
        refreshStatus()
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
        // The Activity can be recreated while the system overlay-permission screen is open, in
        // which case the launcher result may be delivered to the old instance only. Resume the
        // pending flow here once the permission has been granted.
        if (startPending && overlayRequested && Settings.canDrawOverlays(this)) {
            overlayRequested = false
            continueStartFlow()
        }
    }

    override fun onPause() {
        super.onPause()
        if (::apiKeyInput.isInitialized && settingsLoaded) saveSettings(showToast = false)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_START_PENDING, startPending)
        outState.putBoolean(STATE_NOTIFICATION_ASKED, notificationAsked)
        outState.putBoolean(STATE_OVERLAY_REQUESTED, overlayRequested)
        outState.putBoolean(STATE_NOTIFICATION_DENIED_ONCE, notificationPermissionDeniedOnce)
    }

    // ------------------------------------------------------------------------------------------
    // Start / stop flow
    // ------------------------------------------------------------------------------------------

    private fun onStartClicked() {
        if (!settingsLoaded) {
            // loadSettings() is still decrypting the saved key on an IO thread; do not validate
            // against a field that has not been filled yet.
            toast("Still loading settings… tap again in a moment.")
            return
        }
        val key = apiKeyInput.text?.toString().orEmpty()
        if (key.isBlank()) {
            apiKeyLayout.error = "Enter your Gemini API key"
            apiKeyInput.requestFocus()
            return
        }
        apiKeyLayout.error = null
        settings.model = modelInput.text?.toString().orEmpty()
        settings.prompt = promptInput.text?.toString().orEmpty()
        settings.drawToSelect = drawSwitch.isChecked
        startPending = true
        // Persist the key before walking through the permission dialogs so the service can read
        // it as soon as screen capture is granted (the save runs on an IO thread).
        lifecycleScope.launch {
            if (!settings.saveApiKey(key)) {
                startPending = false
                toast("Could not save the API key. Try again.")
                return@launch
            }
            continueStartFlow()
        }
    }

    /** Walks through overlay → notification → screen-capture permissions, one at a time. */
    private fun continueStartFlow() {
        if (!Settings.canDrawOverlays(this)) {
            requestOverlayPermission()
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED &&
            !notificationAsked
        ) {
            notificationAsked = true
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        requestScreenCapture()
    }

    private fun requestOverlayPermission() {
        overlayRequested = true
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        )
        try {
            overlayPermissionLauncher.launch(intent)
        } catch (e: Exception) {
            overlayPermissionLauncher.launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
        }
    }

    /** Lets the user grant notifications again after a previous denial (or from settings). */
    private fun requestNotificationPermissionOrSettings() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            openNotificationSettings()
            return
        }
        val permission = Manifest.permission.POST_NOTIFICATIONS
        if (ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED) {
            openNotificationSettings()
            return
        }
        if (notificationPermissionDeniedOnce) {
            // Android stops showing the permission dialog after a denial; the system settings page
            // is the only reliable way for the user to allow notifications again.
            openNotificationSettings()
            return
        }
        notificationAsked = true
        notificationPermissionLauncher.launch(permission)
    }

    private fun openNotificationSettings() {
        try {
            startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            })
        } catch (e: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            } catch (e2: Exception) {
                toast("Could not open notification settings")
            }
        }
    }

    private fun requestScreenCapture() {
        val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            // Capture the whole display so the bubble can read whatever app is in front.
            manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            manager.createScreenCaptureIntent()
        }
        screenCaptureLauncher.launch(intent)
    }

    private fun onStopClicked() {
        stopService(Intent(this, OverlayService::class.java))
        serviceStatus.postDelayed({ refreshStatus() }, 300)
    }

    // ------------------------------------------------------------------------------------------
    // Settings
    // ------------------------------------------------------------------------------------------

    private fun loadSettings() {
        modelInput.setText(settings.model)
        promptInput.setText(settings.prompt)
        drawSwitch.isChecked = settings.drawToSelect
        // Reading/decrypting the API key touches the Android Keystore; do it off the main thread.
        lifecycleScope.launch {
            val key = settings.loadApiKey()
            if (key == null) {
                apiKeyLoadFailed = true
                toast("Could not read the saved API key. Enter it again and tap Save.")
                apiKeyLayout.error = "Could not read the saved API key"
            } else {
                apiKeyInput.setText(key)
            }
            settingsLoaded = true
        }
    }

    /** Saves all fields. The API key is encrypted on an IO thread; the rest is synchronous. */
    private fun saveSettings(showToast: Boolean) {
        settings.model = modelInput.text?.toString().orEmpty()
        settings.prompt = promptInput.text?.toString().orEmpty()
        settings.drawToSelect = drawSwitch.isChecked
        val key = apiKeyInput.text?.toString().orEmpty()
        val model = settings.model
        val prompt = settings.prompt
        // If reading the stored key failed and the user has not typed a new one, leave the stored
        // (possibly still recoverable) value untouched instead of overwriting it with a blank.
        if (apiKeyLoadFailed && key.isBlank()) return
        apiKeyLoadFailed = false
        persistScope.launch {
            val saved = settings.saveApiKey(key)
            withContext(Dispatchers.Main) {
                if (!saved) {
                    toast("Could not save the API key. Try again.")
                } else if (showToast) {
                    modelInput.setText(model)
                    promptInput.setText(prompt)
                    toast("Settings saved")
                }
            }
        }
    }

    /** Loads the models available to the user's API key and lets them pick one. */
    private fun chooseModel(button: MaterialButton) {
        val key = apiKeyInput.text?.toString().orEmpty().trim()
        if (key.isEmpty()) {
            apiKeyLayout.error = "Enter your Gemini API key first"
            apiKeyInput.requestFocus()
            return
        }
        apiKeyLayout.error = null
        val originalText = button.text
        button.isEnabled = false
        button.text = "Loading models…"
        lifecycleScope.launch {
            try {
                val models = GeminiApiClient().listModels(key)
                if (models.isEmpty()) {
                    toast("No models available for this API key.")
                    return@launch
                }
                val current = GeminiApiClient.normalizeModelId(modelInput.text?.toString().orEmpty())
                val labels = models.map { m ->
                    val mark = if (m.id == current) "✓ " else ""
                    "$mark${m.displayName}\n${m.id}"
                }.toTypedArray()
                MaterialAlertDialogBuilder(this@MainActivity)
                    .setTitle("Choose a model (${models.size})")
                    .setItems(labels) { _, which ->
                        val chosen = models[which]
                        modelInput.setText(chosen.id)
                        settings.model = chosen.id
                        toast("Model set to ${chosen.displayName}")
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast("Could not load models: ${e.message}")
            } finally {
                button.isEnabled = true
                button.text = originalText
            }
        }
    }

    private fun refreshStatus() {
        if (!::overlayStatus.isInitialized) return
        val overlayOk = Settings.canDrawOverlays(this)
        overlayStatus.text = statusLine("Display over other apps", overlayOk)
        overlayButton.visibility = if (overlayOk) View.GONE else View.VISIBLE

        val notifOk = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        notificationStatus.text = statusLine("Notifications", notifOk)
        notificationButton.visibility = if (notifOk) View.GONE else View.VISIBLE

        val running = OverlayService.isRunning
        serviceStatus.text = if (running) "● Floating bubble is running" else "○ Floating bubble is stopped"
        serviceStatus.setTextColor(
            if (running) 0xFF188038.toInt() else 0xFF5F6368.toInt()
        )
        startButton.isEnabled = !running
        stopButton.isEnabled = running
    }

    private fun statusLine(label: String, ok: Boolean): String =
        if (ok) "✓  $label: granted" else "✗  $label: not granted"

    // ------------------------------------------------------------------------------------------
    // UI construction
    // ------------------------------------------------------------------------------------------

    private fun buildContent(): View {
        val scroll = ScrollView(this).apply {
            isFillViewport = true
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(24))
        }
        scroll.addView(root)

        ViewCompat.setOnApplyWindowInsetsListener(scroll) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime() or
                    WindowInsetsCompat.Type.displayCutout()
            )
            v.updatePadding(left = bars.left, top = bars.top, right = bars.right, bottom = bars.bottom)
            insets
        }

        root.addView(TextView(this).apply {
            text = getString(R.string.app_name)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
            typeface = Typeface.DEFAULT_BOLD
        })
        root.addView(TextView(this).apply {
            text = "A floating bubble that screenshots whatever is on screen and asks Gemini about it."
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(0, dp(4), 0, dp(16))
        })

        // --- Settings card ---
        val settingsCard = card()
        val settingsBox = cardContent(settingsCard, "Gemini settings")

        apiKeyLayout = textField("Gemini API key").apply {
            endIconMode = TextInputLayout.END_ICON_PASSWORD_TOGGLE
        }
        apiKeyInput = apiKeyLayout.editText as TextInputEditText
        apiKeyInput.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        apiKeyInput.typeface = Typeface.MONOSPACE
        settingsBox.addView(apiKeyLayout)

        settingsBox.addView(MaterialButton(this, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
            text = "Get a free API key from Google AI Studio"
            isAllCaps = false
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setOnClickListener {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/app/apikey")))
                } catch (e: Exception) {
                    toast("No browser available")
                }
            }
        })

        val modelLayout = textField("Model ID (e.g. ${SettingsStore.DEFAULT_MODEL})")
        modelInput = modelLayout.editText as TextInputEditText
        modelInput.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        settingsBox.addView(modelLayout)

        val chooseModelButton = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle)
        chooseModelButton.apply {
            text = "Choose model (all models your key can use)"
            isAllCaps = false
            setOnClickListener { chooseModel(this) }
        }
        settingsBox.addView(chooseModelButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(8) })

        val promptLayout = textField("Prompt sent with each screenshot")
        promptInput = promptLayout.editText as TextInputEditText
        promptInput.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        promptInput.minLines = 3
        promptInput.maxLines = 8
        promptInput.gravity = Gravity.TOP or Gravity.START
        settingsBox.addView(promptLayout)

        drawSwitch = MaterialSwitch(this).apply {
            text = "Draw to select: tapping the bubble lets you circle/doodle the part of the screen to ask about"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setOnCheckedChangeListener { _, checked -> settings.drawToSelect = checked }
        }
        settingsBox.addView(drawSwitch, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(8) })

        val settingsButtons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        settingsButtons.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Reset prompt"
            setOnClickListener {
                promptInput.setText(SettingsStore.DEFAULT_PROMPT)
                modelInput.setText(SettingsStore.DEFAULT_MODEL)
            }
        })
        settingsButtons.addView(MaterialButton(this).apply {
            text = "Save"
            setOnClickListener { saveSettings(showToast = true) }
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginStart = dp(8) })
        settingsBox.addView(settingsButtons)
        root.addView(settingsCard)

        // --- Permissions card ---
        val permCard = card()
        val permBox = cardContent(permCard, "Permissions")
        overlayStatus = statusText()
        permBox.addView(overlayStatus)
        notificationStatus = statusText()
        permBox.addView(notificationStatus)
        permBox.addView(TextView(this).apply {
            text = "Screen capture is requested every time you start the bubble."
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, dp(4), 0, dp(4))
        })
        overlayButton = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Grant overlay permission"
            setOnClickListener { requestOverlayPermission() }
        }
        permBox.addView(overlayButton)
        notificationButton = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Allow notifications"
            setOnClickListener { requestNotificationPermissionOrSettings() }
        }
        permBox.addView(notificationButton)
        root.addView(permCard)

        // --- Control card ---
        val controlCard = card()
        val controlBox = cardContent(controlCard, "Floating bubble")
        serviceStatus = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(8))
        }
        controlBox.addView(serviceStatus)
        startButton = MaterialButton(this).apply {
            text = "Start floating bubble"
            setOnClickListener { onStartClicked() }
        }
        controlBox.addView(startButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        stopButton = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Stop"
            setOnClickListener { onStopClicked() }
        }
        controlBox.addView(stopButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        controlBox.addView(TextView(this).apply {
            text = "How to use:\n" +
                "1. Tap Start and allow screen capture (choose \"Entire screen\").\n" +
                "2. Open any app with a question on screen.\n" +
                "3. Tap the bubble, then circle or doodle over what you want to ask about. " +
                "It is sent automatically and the answer appears in a floating card. Press Back to cancel.\n" +
                "4. While an answer is open, tap the bubble to hide it and tap again to show it. " +
                "The answer stays until you press ✕; after that, a tap scans again.\n" +
                "5. Drag the bubble to move it; long-press it to stop."
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, dp(10), 0, 0)
        })
        root.addView(controlCard)

        return scroll
    }

    private fun card(): MaterialCardView = MaterialCardView(this).apply {
        radius = dp(16).toFloat()
        cardElevation = dp(1).toFloat()
        useCompatPadding = true
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(8) }
    }

    private fun cardContent(card: MaterialCardView, title: String): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        box.addView(TextView(this).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(8))
        })
        card.addView(box)
        return box
    }

    private fun textField(hint: String): TextInputLayout {
        val layout = TextInputLayout(this).apply {
            this.hint = hint
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        val edit = TextInputEditText(layout.context)
        layout.addView(edit, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        return layout
    }

    private fun statusText(): TextView = TextView(this).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        setPadding(0, dp(2), 0, dp(2))
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics).toInt()

    companion object {
        private const val STATE_START_PENDING = "state_start_pending"
        private const val STATE_NOTIFICATION_ASKED = "state_notification_asked"
        private const val STATE_OVERLAY_REQUESTED = "state_overlay_requested"
        private const val STATE_NOTIFICATION_DENIED_ONCE = "state_notification_denied_once"

        /**
         * Application-lifetime scope for persisting the API key. It must not be tied to the
         * Activity: the save started in onPause has to finish even if the Activity is destroyed.
         */
        private val persistScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
