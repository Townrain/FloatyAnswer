#!/usr/bin/env node
/**
 * Sync FloatyAnswer's provider_data.json from upstream deepseek-ai/deepseek-harness.
 *
 * Upstream sources inspected from deepseek-ai/deepseek-harness (default branch: master):
 *   1. packages/llm/llm-deepseek/src/models.ts       -> Official DeepSeek model definitions
 *   2. packages/llm/llm-pi-ai/src/provider-data.generated.ts -> Provider endpoints
 *   3. pnpm-workspace.yaml & packages/llm/llm-pi-ai/package.json -> Pinned @earendil-works/pi-ai version
 *   4. Installed @earendil-works/pi-ai@<version>     -> Complete per-model catalog metadata
 *      (id, name, input modalities, reasoning, thinkingLevelMap, contextWindow, maxTokens)
 *
 * Usage:
 *   node scripts/sync_deepseek_harness_catalog.mjs [--output PATH] [--summary-out PATH] [--force-timestamp]
 */

import { execFileSync } from 'node:child_process'
import { mkdtempSync, readFileSync, rmSync, writeFileSync, existsSync, mkdirSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'

const __dirname = dirname(fileURLToPath(import.meta.url))
const REPO_ROOT = resolve(__dirname, '..')
const DEFAULT_OUTPUT = join(REPO_ROOT, 'app', 'src', 'main', 'assets', 'provider_data.json')

const UPSTREAM_REPO = 'deepseek-ai/deepseek-harness'
const UPSTREAM_BRANCH = 'master'
const TRACKED_UPSTREAM_PATHS = [
  'packages/llm/llm-deepseek/src/models.ts',
  'packages/llm/llm-pi-ai/src/provider-data.generated.ts',
  'packages/llm/llm-pi-ai/package.json',
  'pnpm-workspace.yaml',
]

// Providers in pi-ai that are incompatible with API-key HTTP chat completions
// (e.g., SigV4 / GCP OAuth / ChatGPT OAuth / templated URLs / empty catalog)
const SKIPPED_PI_AI_PROVIDERS = new Set([
  'amazon-bedrock',
  'azure',
  'cloudflare-ai-gateway',
  'cloudflare-workers-ai',
  'google-ai-ultra',
  'google-vertex',
  'openai-codex',
  'radius',
  'typesafe',
])

// Map pi-ai provider IDs to FloatyAnswer canonical provider IDs so existing users keep their configs
const PROVIDER_ID_ALIAS = {
  'google': 'gemini',
  'moonshotai-cn': 'moonshot',
  'xiaomi': 'mimo',
  'xai': 'grok',
  'minimax-cn': 'minimax',
  'minimax': 'minimax-global',
  'github-copilot': 'copilot',
  'opencode': 'opencode-zen',
}

// OpenAI-compatible endpoint overrides where pi-ai stores native non-OpenAI paths
const API_HOST_OVERRIDES = {
  'deepseek': 'https://api.deepseek.com/v1',
  'gemini': 'https://generativelanguage.googleapis.com/v1beta/openai',
  'anthropic': 'https://api.anthropic.com/v1',
  'fireworks': 'https://api.fireworks.ai/inference/v1',
  'mistral': 'https://api.mistral.ai/v1',
  'openrouter': 'https://openrouter.ai/api/v1',
  'minimax': 'https://api.minimaxi.com/v1',
  'minimax-global': 'https://api.minimax.io/v1',
  'mimo': 'https://api.xiaomimimo.com/v1',
  'opencode-zen': 'https://opencode.ai/zen/v1',
  'opencode-go': 'https://opencode.ai/zen/go/v1',
  'vercel-ai-gateway': 'https://ai-gateway.vercel.sh/v1',
}

const DISPLAY_NAMES = {
  'deepseek': 'DeepSeek',
  'openai': 'OpenAI',
  'anthropic': 'Anthropic',
  'gemini': 'Google Gemini',
  'openrouter': 'OpenRouter',
  'dashscope': '阿里百炼',
  'silicon': '硅基流动',
  'zhipu': '智谱清言',
  'zai': 'Z.AI',
  'zai-coding-cn': '智谱 GLM 编程版',
  'moonshot': 'Kimi',
  'moonshotai': 'Kimi (国际)',
  'kimi-coding': 'Kimi 编程版',
  'mimo': 'MiMo (小米)',
  'xiaomi-token-plan-cn': 'MiMo Token Plan (国内)',
  'xiaomi-token-plan-sgp': 'MiMo Token Plan (新加坡)',
  'xiaomi-token-plan-ams': 'MiMo Token Plan (欧美)',
  'qwen-token-plan-cn': '通义千问 Token Plan (国内)',
  'qwen-token-plan': 'Qwen Token Plan (国际)',
  'qwen-token-plan-individual-cn': '通义千问 个人版 (国内)',
  'qwen-token-plan-individual': 'Qwen 个人版 (国际)',
  'minimax': 'MiniMax (海螺)',
  'minimax-global': 'MiniMax Global',
  'doubao': '豆包 (字节)',
  'hunyuan': '腾讯混元',
  'ant-ling': '蚂蚁百灵',
  'groq': 'Groq',
  'grok': 'Grok (xAI)',
  'together': 'Together AI',
  'fireworks': 'Fireworks AI',
  'huggingface': 'Hugging Face',
  'mistral': 'Mistral AI',
  'nvidia': 'NVIDIA NIM',
  'cerebras': 'Cerebras AI',
  'baseten': 'Baseten',
  'meta': 'Meta Llama API',
  'vercel-ai-gateway': 'Vercel AI Gateway',
  'copilot': 'GitHub Copilot',
  'opencode-zen': 'OpenCode Zen',
  'opencode-go': 'OpenCode Go',
  'ollama': 'Ollama (本地)',
  'perplexity': 'Perplexity',
}

const WEBSITES = {
  'deepseek': { official: 'https://platform.deepseek.com', apiKey: 'https://platform.deepseek.com/api_keys', docs: 'https://platform.deepseek.com/api-docs' },
  'openai': { official: 'https://platform.openai.com', apiKey: 'https://platform.openai.com/api-keys', docs: 'https://platform.openai.com/docs' },
  'anthropic': { official: 'https://console.anthropic.com', apiKey: 'https://console.anthropic.com/settings/keys', docs: 'https://docs.anthropic.com' },
  'gemini': { official: 'https://aistudio.google.com', apiKey: 'https://aistudio.google.com/apikey', docs: 'https://ai.google.dev/docs' },
  'openrouter': { official: 'https://openrouter.ai', apiKey: 'https://openrouter.ai/settings/keys', docs: 'https://openrouter.ai/docs' },
  'dashscope': { official: 'https://dashscope.aliyun.com', apiKey: 'https://dashscope.console.aliyun.com/apiKey', docs: 'https://help.aliyun.com/zh/dashscope/' },
  'silicon': { official: 'https://siliconflow.cn', apiKey: 'https://cloud.siliconflow.cn/account/ak', docs: 'https://docs.siliconflow.cn' },
  'zhipu': { official: 'https://open.bigmodel.cn', apiKey: 'https://open.bigmodel.cn/usercenter/apikeys', docs: 'https://open.bigmodel.cn/dev/api' },
  'zai': { official: 'https://z.ai', apiKey: 'https://z.ai/manage-apikey/apikey-list', docs: 'https://docs.z.ai' },
  'zai-coding-cn': { official: 'https://open.bigmodel.cn', apiKey: 'https://open.bigmodel.cn/usercenter/apikeys', docs: 'https://open.bigmodel.cn/dev/api' },
  'moonshot': { official: 'https://platform.moonshot.cn', apiKey: 'https://platform.moonshot.cn/console/api-keys', docs: 'https://platform.moonshot.cn/docs' },
  'kimi-coding': { official: 'https://kimi.com', apiKey: 'https://www.kimi.com/coding', docs: 'https://platform.moonshot.cn/docs' },
  'mimo': { official: 'https://mimo.xiaomi.com', apiKey: 'https://mimo.xiaomi.com/api-keys', docs: 'https://mimo.xiaomi.com/docs' },
  'minimax': { official: 'https://platform.minimaxi.com', apiKey: 'https://platform.minimaxi.com/user-center/basic-information/interface-key', docs: 'https://platform.minimaxi.com/document' },
  'doubao': { official: 'https://console.volcengine.com/ark', apiKey: 'https://console.volcengine.com/ark/region:ark+cn-beijing/apiKey', docs: 'https://www.volcengine.com/docs/82379' },
  'hunyuan': { official: 'https://cloud.tencent.com/product/hunyuan', apiKey: 'https://console.cloud.tencent.com/hunyuan/api-key', docs: 'https://cloud.tencent.com/document/product/1729' },
  'groq': { official: 'https://console.groq.com', apiKey: 'https://console.groq.com/keys', docs: 'https://console.groq.com/docs' },
  'grok': { official: 'https://console.x.ai', apiKey: 'https://console.x.ai', docs: 'https://docs.x.ai' },
  'together': { official: 'https://api.together.xyz', apiKey: 'https://api.together.ai/settings/api-keys', docs: 'https://docs.together.ai' },
  'fireworks': { official: 'https://fireworks.ai', apiKey: 'https://fireworks.ai/account/api-keys', docs: 'https://docs.fireworks.ai' },
  'huggingface': { official: 'https://huggingface.co', apiKey: 'https://huggingface.co/settings/tokens', docs: 'https://huggingface.co/docs' },
  'mistral': { official: 'https://console.mistral.ai', apiKey: 'https://console.mistral.ai/api-keys', docs: 'https://docs.mistral.ai' },
  'nvidia': { official: 'https://build.nvidia.com', apiKey: 'https://build.nvidia.com', docs: 'https://docs.api.nvidia.com' },
  'cerebras': { official: 'https://cloud.cerebras.ai', apiKey: 'https://cloud.cerebras.ai', docs: 'https://inference-docs.cerebras.ai' },
  'ollama': { official: 'https://ollama.com', apiKey: null, docs: 'https://github.com/ollama/ollama/blob/main/docs/api.md' },
  'perplexity': { official: 'https://perplexity.ai', apiKey: 'https://www.perplexity.ai/settings/api', docs: 'https://docs.perplexity.ai' },
}

// Supplementary domestic / local providers not present in pi-ai's catalog
const SUPPLEMENTARY_PROVIDERS = [
  {
    id: 'dashscope',
    name: DISPLAY_NAMES['dashscope'],
    type: 'openai',
    apiHost: 'https://dashscope.aliyuncs.com/compatible-mode/v1',
    models: [
      { id: 'qwen-max', name: 'Qwen Max', group: 'Qwen', inputModalities: ['text'], reasoning: false, contextWindow: 131072, maxTokens: 8192 },
      { id: 'qwen-plus', name: 'Qwen Plus', group: 'Qwen', inputModalities: ['text'], reasoning: true, contextWindow: 131072, maxTokens: 16384 },
      { id: 'qwen-turbo', name: 'Qwen Turbo', group: 'Qwen', inputModalities: ['text'], reasoning: false, contextWindow: 1000000, maxTokens: 8192 },
      { id: 'qwen-vl-max', name: 'Qwen VL Max', group: 'Qwen', inputModalities: ['text', 'image'], reasoning: false, contextWindow: 131072, maxTokens: 8192 },
      { id: 'qwen-vl-plus', name: 'Qwen VL Plus', group: 'Qwen', inputModalities: ['text', 'image'], reasoning: false, contextWindow: 131072, maxTokens: 8192 },
      { id: 'qvq-max', name: 'QVQ Max', group: 'Qwen', inputModalities: ['text', 'image'], reasoning: true, contextWindow: 131072, maxTokens: 8192 },
    ],
  },
  {
    id: 'silicon',
    name: DISPLAY_NAMES['silicon'],
    type: 'openai',
    apiHost: 'https://api.siliconflow.cn/v1',
    models: [
      { id: 'deepseek-ai/DeepSeek-V3', name: 'DeepSeek-V3', group: 'DeepSeek', inputModalities: ['text'], reasoning: false, contextWindow: 131072, maxTokens: 8192 },
      { id: 'deepseek-ai/DeepSeek-R1', name: 'DeepSeek-R1', group: 'DeepSeek', inputModalities: ['text'], reasoning: true, contextWindow: 131072, maxTokens: 16384 },
      { id: 'Qwen/Qwen2.5-72B-Instruct', name: 'Qwen2.5-72B-Instruct', group: 'Qwen', inputModalities: ['text'], reasoning: false, contextWindow: 32768, maxTokens: 8192 },
      { id: 'Qwen/Qwen2.5-VL-72B-Instruct', name: 'Qwen2.5-VL-72B-Instruct', group: 'Qwen', inputModalities: ['text', 'image'], reasoning: false, contextWindow: 32768, maxTokens: 8192 },
    ],
  },
  {
    id: 'zhipu',
    name: DISPLAY_NAMES['zhipu'],
    type: 'openai',
    apiHost: 'https://open.bigmodel.cn/api/paas/v4',
    models: [
      { id: 'glm-5', name: 'GLM-5', group: 'GLM', inputModalities: ['text'], reasoning: true, contextWindow: 200000, maxTokens: 65536 },
      { id: 'glm-5v-turbo', name: 'GLM-5V Turbo', group: 'GLM', inputModalities: ['text', 'image'], reasoning: true, contextWindow: 128000, maxTokens: 32768 },
      { id: 'glm-4.6v', name: 'GLM-4.6V', group: 'GLM', inputModalities: ['text', 'image'], reasoning: true, contextWindow: 128000, maxTokens: 16384 },
      { id: 'glm-4-plus', name: 'GLM-4 Plus', group: 'GLM', inputModalities: ['text'], reasoning: false, contextWindow: 128000, maxTokens: 8192 },
      { id: 'glm-4-flash', name: 'GLM-4 Flash', group: 'GLM', inputModalities: ['text'], reasoning: false, contextWindow: 128000, maxTokens: 8192 },
    ],
  },
  {
    id: 'doubao',
    name: DISPLAY_NAMES['doubao'],
    type: 'openai',
    apiHost: 'https://ark.cn-beijing.volces.com/api/v3',
    models: [
      { id: 'doubao-seed-1-8-251228', name: 'Doubao Seed 1.8', group: 'Doubao', inputModalities: ['text', 'image'], reasoning: true, contextWindow: 256000, maxTokens: 32768 },
      { id: 'doubao-1-5-pro-32k-250115', name: 'Doubao 1.5 Pro', group: 'Doubao', inputModalities: ['text'], reasoning: false, contextWindow: 32768, maxTokens: 8192 },
      { id: 'doubao-1-5-vision-pro-32k-250115', name: 'Doubao 1.5 Vision Pro', group: 'Doubao', inputModalities: ['text', 'image'], reasoning: false, contextWindow: 32768, maxTokens: 8192 },
    ],
  },
  {
    id: 'hunyuan',
    name: DISPLAY_NAMES['hunyuan'],
    type: 'openai',
    apiHost: 'https://api.hunyuan.cloud.tencent.com/v1',
    models: [
      { id: 'hunyuan-turbos-latest', name: 'Hunyuan TurboS', group: 'Hunyuan', inputModalities: ['text'], reasoning: false, contextWindow: 32768, maxTokens: 8192 },
      { id: 'hunyuan-t1-latest', name: 'Hunyuan T1', group: 'Hunyuan', inputModalities: ['text'], reasoning: true, contextWindow: 65536, maxTokens: 16384 },
      { id: 'hunyuan-vision', name: 'Hunyuan Vision', group: 'Hunyuan', inputModalities: ['text', 'image'], reasoning: false, contextWindow: 32768, maxTokens: 8192 },
    ],
  },
  {
    id: 'ollama',
    name: DISPLAY_NAMES['ollama'],
    type: 'ollama',
    apiHost: 'http://localhost:11434/v1',
    models: [
      { id: 'qwen2.5', name: 'Qwen 2.5', group: 'Qwen', inputModalities: ['text'], reasoning: false, contextWindow: 32768, maxTokens: 8192 },
      { id: 'deepseek-r1', name: 'DeepSeek R1', group: 'DeepSeek', inputModalities: ['text'], reasoning: true, contextWindow: 65536, maxTokens: 16384 },
      { id: 'llama3.1', name: 'Llama 3.1', group: 'Llama', inputModalities: ['text'], reasoning: false, contextWindow: 131072, maxTokens: 8192 },
      { id: 'llava', name: 'LLaVA', group: 'LLaVA', inputModalities: ['text', 'image'], reasoning: false, contextWindow: 32768, maxTokens: 4096 },
    ],
  },
  {
    id: 'perplexity',
    name: DISPLAY_NAMES['perplexity'],
    type: 'openai',
    apiHost: 'https://api.perplexity.ai/chat/completions',
    models: [
      { id: 'sonar', name: 'Sonar', group: 'Perplexity', inputModalities: ['text'], reasoning: false, contextWindow: 128000, maxTokens: 8192 },
      { id: 'sonar-pro', name: 'Sonar Pro', group: 'Perplexity', inputModalities: ['text'], reasoning: false, contextWindow: 200000, maxTokens: 8192 },
      { id: 'sonar-reasoning-pro', name: 'Sonar Reasoning Pro', group: 'Perplexity', inputModalities: ['text'], reasoning: true, contextWindow: 128000, maxTokens: 16384 },
    ],
  },
]

// Supplementary official DeepSeek legacy chat/reasoner IDs alongside deepseek-harness's V4 catalog
const DEEPSEEK_LEGACY_MODELS = [
  { id: 'deepseek-chat', name: 'DeepSeek Chat', group: 'DeepSeek', inputModalities: ['text'], reasoning: false, contextWindow: 131072, maxTokens: 8192 },
  { id: 'deepseek-reasoner', name: 'DeepSeek Reasoner', group: 'DeepSeek', inputModalities: ['text'], reasoning: true, reasoningEfforts: ['high'], contextWindow: 131072, maxTokens: 65536 },
]

function ghHeaders() {
  const headers = {
    'User-Agent': 'FloatyAnswer-Catalog-Sync',
    'Accept': 'application/vnd.github+json',
  }
  const token = process.env.GITHUB_TOKEN || process.env.GH_TOKEN
  if (token) headers['Authorization'] = `Bearer ${token}`
  return headers
}

async function fetchWithRetry(url, headers, attempts = 3) {
  let lastErr
  for (let i = 0; i < attempts; i++) {
    try {
      const res = await fetch(url, { headers })
      if (!res.ok) throw new Error(`HTTP ${res.status} fetching ${url}`)
      return res
    } catch (err) {
      lastErr = err
      if (i < attempts - 1) await new Promise(r => setTimeout(r, 800 * (i + 1)))
    }
  }
  throw lastErr
}

function ghApiText(endpoint, jqExpr = null) {
  const args = ['api', endpoint]
  if (jqExpr) args.push('--jq', jqExpr)
  return execFileSync('gh', args, { encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'] })
}

async function fetchJson(apiPath) {
  const url = `https://api.github.com/${apiPath}`
  try {
    const res = await fetchWithRetry(url, ghHeaders())
    return await res.json()
  } catch (err) {
    // Fallback to gh CLI (honors system proxy / auth in local dev environments)
    try {
      return JSON.parse(ghApiText(apiPath))
    } catch {
      throw err
    }
  }
}

async function fetchRawFile(repoPath) {
  const url = `https://raw.githubusercontent.com/${UPSTREAM_REPO}/${UPSTREAM_BRANCH}/${repoPath}`
  try {
    const res = await fetchWithRetry(url, { 'User-Agent': 'FloatyAnswer-Catalog-Sync' })
    return await res.text()
  } catch (err) {
    // Fallback to GitHub Contents API via gh CLI
    try {
      const b64 = ghApiText(`repos/${UPSTREAM_REPO}/contents/${repoPath}?ref=${UPSTREAM_BRANCH}`, '.content').trim()
      return Buffer.from(b64, 'base64').toString('utf8')
    } catch {
      throw err
    }
  }
}

async function getLatestCatalogCommit() {
  let latest = null
  for (const path of TRACKED_UPSTREAM_PATHS) {
    const commits = await fetchJson(
      `repos/${UPSTREAM_REPO}/commits?sha=${UPSTREAM_BRANCH}&path=${encodeURIComponent(path)}&per_page=1`
    )
    const c = commits[0]
    if (!c) continue
    const date = c.commit?.committer?.date || c.commit?.author?.date || ''
    if (!latest || date > latest.date) {
      latest = { sha: c.sha, date, message: (c.commit?.message || '').split('\n')[0] }
    }
  }
  return latest || { sha: 'unknown', date: new Date().toISOString(), message: '' }
}

function parsePiAiVersion(workspaceYaml, pkgJsonText) {
  // Prefer exact pinned version in pnpm-workspace.yaml (e.g. '@earendil-works/pi-ai@1.11.0')
  const exactMatch = workspaceYaml.match(/@earendil-works\/pi-ai@([0-9]+\.[0-9]+\.[0-9]+(?:-[0-9A-Za-z.-]+)?)/)
  if (exactMatch) return exactMatch[1]
  // Fallback to packages/llm/llm-pi-ai/package.json dependency range
  const pkg = JSON.parse(pkgJsonText)
  const dep = pkg.dependencies?.['@earendil-works/pi-ai']
  if (!dep) throw new Error('Could not find @earendil-works/pi-ai version in upstream deepseek-harness')
  return dep.replace(/^[\^~]/, '')
}

function parseDeepSeekModelsTs(tsSource) {
  const constWindowMatch = tsSource.match(/const\s+OFFICIAL_CONTEXT_WINDOW\s*=\s*([0-9_]+)/)
  const defaultWindow = constWindowMatch ? Number(constWindowMatch[1].replace(/_/g, '')) : 1048576
  const models = []
  const objRegex = /\{\s*id:\s*['"]([^'"]+)['"]([\s\S]*?)\}/g
  for (const m of tsSource.matchAll(objRegex)) {
    const id = m[1]
    const body = m[2]
    const name = body.match(/name:\s*['"]([^'"]+)['"]/)?.[1] || id
    const modMatch = body.match(/inputModalities:\s*\[([^\]]+)\]/)
    const inputModalities = modMatch
      ? [...modMatch[1].matchAll(/['"]([^'"]+)['"]/g)].map(x => x[1])
      : ['text']
    const cwRaw = body.match(/contextWindow:\s*([0-9_]+|OFFICIAL_CONTEXT_WINDOW)/)?.[1]
    const contextWindow = cwRaw === 'OFFICIAL_CONTEXT_WINDOW'
      ? defaultWindow
      : (cwRaw ? Number(cwRaw.replace(/_/g, '')) : defaultWindow)
    models.push({ id, name, inputModalities, contextWindow })
  }
  return models
}

function parseProviderDataGeneratedTs(tsSource) {
  const result = {}
  const lineRegex = /'([^']+)':\s*\{([^}]+)\}/g
  for (const m of tsSource.matchAll(lineRegex)) {
    const id = m[1]
    const body = m[2]
    const baseUrl = body.match(/defaultBaseURL:\s*'([^']+)'/)?.[1]
    if (baseUrl) result[id] = baseUrl
  }
  return result
}

function inferGroup(modelId) {
  const lower = modelId.toLowerCase()
  const patterns = [
    ['deepseek', 'DeepSeek'],
    ['gpt-', 'GPT'],
    ['chatgpt-', 'GPT'],
    ['claude', 'Claude'],
    ['gemini', 'Gemini'],
    ['gemma', 'Gemma'],
    ['qwen', 'Qwen'],
    ['qvq', 'Qwen'],
    ['glm-', 'GLM'],
    ['kimi', 'Kimi'],
    ['moonshot', 'Kimi'],
    ['doubao', 'Doubao'],
    ['minimax', 'MiniMax'],
    ['mimo', 'MiMo'],
    ['llama', 'Llama'],
    ['mistral', 'Mistral'],
    ['mixtral', 'Mistral'],
    ['pixtral', 'Mistral'],
    ['grok', 'Grok'],
    ['hunyuan', 'Hunyuan'],
    ['ling-', 'Ling'],
    ['ring-', 'Ling'],
  ]
  for (const [key, group] of patterns) {
    if (lower.includes(key)) return group
  }
  if (/^(o1|o3|o4)\b/.test(lower)) return 'OpenAI o-series'
  const first = modelId.replace('/', '-').split('-')[0]
  return first ? first[0].toUpperCase() + first.slice(1) : 'Other'
}

function inferProviderType(canonicalId, piAiModels) {
  if (canonicalId === 'anthropic') return 'anthropic'
  if (canonicalId === 'gemini') return 'gemini'
  if (canonicalId === 'ollama') return 'ollama'
  if (piAiModels.length > 0 && piAiModels.every(m => m.api === 'anthropic-messages') && !API_HOST_OVERRIDES[canonicalId]) {
    return 'anthropic'
  }
  return 'openai'
}

function extractReasoningEfforts(model) {
  if (!model.reasoning) return undefined
  const map = model.thinkingLevelMap
  if (!map || typeof map !== 'object') return ['low', 'medium', 'high']
  const levels = Object.entries(map)
    .filter(([, wire]) => wire !== null && wire !== undefined)
    .map(([level]) => level)
  return levels.length > 0 ? levels : ['low', 'high']
}

async function loadPiAiCatalog(piAiVersion) {
  const workDir = mkdtempSync(join(tmpdir(), 'floaty-piai-'))
  try {
    const installArgs = ['--prefix', workDir, 'install', '--no-save', '--ignore-scripts', '--no-audit', '--no-fund', `@earendil-works/pi-ai@${piAiVersion}`]
    if (process.platform === 'win32') {
      execFileSync('cmd.exe', ['/d', '/s', '/c', 'npm', ...installArgs], { stdio: 'pipe' })
    } else {
      execFileSync('npm', installArgs, { stdio: 'pipe' })
    }
    const entryPath = join(workDir, 'node_modules', '@earendil-works', 'pi-ai', 'dist', 'providers', 'all.js')
    const mod = await import(pathToFileURL(entryPath).href)
    const catalog = {}
    for (const pid of mod.getBuiltinProviders()) {
      catalog[pid] = mod.getBuiltinModels(pid)
    }
    return catalog
  } finally {
    rmSync(workDir, { recursive: true, force: true })
  }
}

function normalizeModel(raw) {
  const modalities = Array.isArray(raw.input) && raw.input.length > 0
    ? raw.input.filter(x => x === 'text' || x === 'image')
    : (Array.isArray(raw.inputModalities) && raw.inputModalities.length > 0 ? raw.inputModalities : ['text'])
  const entry = {
    id: raw.id,
    name: raw.name || raw.id,
    group: raw.group || inferGroup(raw.id),
    inputModalities: modalities.length > 0 ? modalities : ['text'],
    reasoning: Boolean(raw.reasoning),
  }
  const efforts = raw.reasoningEfforts || extractReasoningEfforts(raw)
  if (efforts && efforts.length > 0) entry.reasoningEfforts = efforts
  if (typeof raw.contextWindow === 'number' && raw.contextWindow > 0) entry.contextWindow = raw.contextWindow
  if (typeof raw.maxTokens === 'number' && raw.maxTokens > 0) entry.maxTokens = raw.maxTokens
  return entry
}

function computeDiffSummary(prevData, nextData) {
  const prevProviders = new Map((prevData?.providers || []).map(p => [p.id, p]))
  const nextProviders = new Map((nextData.providers || []).map(p => [p.id, p]))

  const addedProviders = []
  const removedProviders = []
  const addedModels = []
  const removedModels = []

  for (const [id, p] of nextProviders) {
    if (!prevProviders.has(id)) addedProviders.push(id)
    const oldIds = new Set((prevProviders.get(id)?.models || []).map(m => m.id))
    for (const m of p.models) {
      if (!oldIds.has(m.id)) addedModels.push(`${id}/${m.id}`)
    }
  }
  for (const [id, p] of prevProviders) {
    if (!nextProviders.has(id)) removedProviders.push(id)
    const newIds = new Set((nextProviders.get(id)?.models || []).map(m => m.id))
    for (const m of p.models) {
      if (!newIds.has(m.id)) removedModels.push(`${id}/${m.id}`)
    }
  }

  return { addedProviders, removedProviders, addedModels, removedModels }
}

async function main() {
  const args = process.argv.slice(2)
  const outIdx = args.indexOf('--output')
  const outputPath = outIdx >= 0 && args[outIdx + 1] ? resolve(args[outIdx + 1]) : DEFAULT_OUTPUT
  const summaryIdx = args.indexOf('--summary-out')
  const summaryOutPath = summaryIdx >= 0 && args[summaryIdx + 1] ? resolve(args[summaryIdx + 1]) : null
  const forceTimestamp = args.includes('--force-timestamp')

  console.log(`Fetching upstream metadata from ${UPSTREAM_REPO}@${UPSTREAM_BRANCH}...`)
  const [latestCommit, deepseekModelsTs, providerDataTs, pkgJsonText, workspaceYaml] = await Promise.all([
    getLatestCatalogCommit(),
    fetchRawFile('packages/llm/llm-deepseek/src/models.ts'),
    fetchRawFile('packages/llm/llm-pi-ai/src/provider-data.generated.ts'),
    fetchRawFile('packages/llm/llm-pi-ai/package.json'),
    fetchRawFile('pnpm-workspace.yaml'),
  ])

  const piAiVersion = parsePiAiVersion(workspaceYaml, pkgJsonText)
  const officialDeepSeekModels = parseDeepSeekModelsTs(deepseekModelsTs)
  const generatedEndpoints = parseProviderDataGeneratedTs(providerDataTs)
  console.log(`Upstream commit: ${latestCommit.sha.slice(0, 7)} (${latestCommit.date}), @earendil-works/pi-ai@${piAiVersion}`)

  const piAiCatalog = await loadPiAiCatalog(piAiVersion)

  const providersById = new Map()

  for (const [piId, rawModels] of Object.entries(piAiCatalog)) {
    if (SKIPPED_PI_AI_PROVIDERS.has(piId)) continue
    const chatModels = rawModels.filter(m => !m.type || m.type === 'chat')
    if (chatModels.length === 0) continue

    const canonicalId = PROVIDER_ID_ALIAS[piId] || piId
    const baseUrl = API_HOST_OVERRIDES[canonicalId]
      || generatedEndpoints[piId]
      || chatModels[0]?.baseUrl
      || ''
    if (!baseUrl || baseUrl.includes('{')) continue

    const modelMap = new Map()
    for (const raw of chatModels) {
      if (!modelMap.has(raw.id)) {
        modelMap.set(raw.id, normalizeModel(raw))
      }
    }

    // Merge DeepSeek official catalog entries from llm-deepseek/src/models.ts
    if (canonicalId === 'deepseek') {
      for (const official of officialDeepSeekModels) {
        const existing = modelMap.get(official.id)
        modelMap.set(official.id, normalizeModel({
          ...(existing || {}),
          ...official,
          reasoning: existing?.reasoning ?? true,
          maxTokens: existing?.maxTokens ?? 65536,
        }))
      }
      for (const legacy of DEEPSEEK_LEGACY_MODELS) {
        if (!modelMap.has(legacy.id)) modelMap.set(legacy.id, normalizeModel(legacy))
      }
    }

    const web = WEBSITES[canonicalId]
    providersById.set(canonicalId, {
      id: canonicalId,
      name: DISPLAY_NAMES[canonicalId] || canonicalId,
      type: inferProviderType(canonicalId, chatModels),
      apiHost: baseUrl,
      anthropicApiHost: canonicalId === 'anthropic' ? 'https://api.anthropic.com' : null,
      models: [...modelMap.values()],
      websites: web ? { official: web.official || null, apiKey: web.apiKey || null, docs: web.docs || null, models: null } : null,
    })
  }

  // Add supplementary domestic / local providers if not already present
  for (const sup of SUPPLEMENTARY_PROVIDERS) {
    if (!providersById.has(sup.id)) {
      const web = WEBSITES[sup.id]
      providersById.set(sup.id, {
        id: sup.id,
        name: sup.name,
        type: sup.type,
        apiHost: sup.apiHost,
        anthropicApiHost: null,
        models: sup.models.map(normalizeModel),
        websites: web ? { official: web.official || null, apiKey: web.apiKey || null, docs: web.docs || null, models: null } : null,
      })
    }
  }

  const priorityOrder = [
    'deepseek', 'dashscope', 'zhipu', 'moonshot', 'mimo', 'silicon',
    'openai', 'anthropic', 'gemini', 'openrouter', 'ollama',
    'minimax', 'doubao', 'hunyuan', 'zai', 'zai-coding-cn', 'kimi-coding',
    'qwen-token-plan-cn', 'groq', 'grok', 'together', 'fireworks',
    'huggingface', 'mistral', 'nvidia', 'cerebras',
  ]
  const priorityIndex = new Map(priorityOrder.map((id, i) => [id, i]))
  const providers = [...providersById.values()].sort((a, b) => {
    const pa = priorityIndex.has(a.id) ? priorityIndex.get(a.id) : 999
    const pb = priorityIndex.has(b.id) ? priorityIndex.get(b.id) : 999
    if (pa !== pb) return pa - pb
    return a.name.localeCompare(b.name, 'en')
  })

  const totalModels = providers.reduce((sum, p) => sum + p.models.length, 0)

  let prevData = null
  if (existsSync(outputPath)) {
    try { prevData = JSON.parse(readFileSync(outputPath, 'utf8')) } catch {}
  }

  const nextCore = {
    source: 'deepseek-harness',
    upstreamRepo: UPSTREAM_REPO,
    upstreamCommit: latestCommit.sha.slice(0, 12),
    piAiVersion,
    providerCount: providers.length,
    modelCount: totalModels,
    providers,
  }

  const prevCore = prevData ? {
    source: prevData.source,
    upstreamRepo: prevData.upstreamRepo,
    upstreamCommit: prevData.upstreamCommit,
    piAiVersion: prevData.piAiVersion,
    providerCount: prevData.providerCount,
    modelCount: prevData.modelCount,
    providers: prevData.providers,
  } : null

  const changed = JSON.stringify(prevCore) !== JSON.stringify(nextCore)
  const prevVersion = typeof prevData?.version === 'number' ? prevData.version : 2
  const nextVersion = changed ? Math.max(3, prevVersion + 1) : prevVersion
  const generatedAt = (changed || forceTimestamp || !prevData?.generatedAt)
    ? new Date().toISOString().replace(/\.\d{3}Z$/, 'Z')
    : prevData.generatedAt

  const output = {
    version: nextVersion,
    generatedAt,
    ...nextCore,
  }

  const diff = computeDiffSummary(prevData, output)

  if (changed || forceTimestamp || !existsSync(outputPath)) {
    mkdirSync(dirname(outputPath), { recursive: true })
    writeFileSync(outputPath, JSON.stringify(output, null, 2) + '\n', 'utf8')
    console.log(`Updated ${outputPath}: v${output.version}, ${output.providerCount} providers, ${output.modelCount} models`)
  } else {
    console.log(`No catalog changes detected (v${output.version}, ${output.providerCount} providers, ${output.modelCount} models)`)
  }

  console.log(`Diff: +${diff.addedProviders.length}/-${diff.removedProviders.length} providers, +${diff.addedModels.length}/-${diff.removedModels.length} models`)

  if (summaryOutPath) {
    const summary = {
      changed,
      version: output.version,
      generatedAt: output.generatedAt,
      upstreamRepo: UPSTREAM_REPO,
      upstreamCommit: latestCommit.sha.slice(0, 12),
      upstreamCommitFull: latestCommit.sha,
      upstreamDate: latestCommit.date,
      piAiVersion,
      providerCount: output.providerCount,
      modelCount: output.modelCount,
      addedProviders: diff.addedProviders,
      removedProviders: diff.removedProviders,
      addedModelsCount: diff.addedModels.length,
      removedModelsCount: diff.removedModels.length,
      addedModelsSample: diff.addedModels.slice(0, 20),
      removedModelsSample: diff.removedModels.slice(0, 20),
    }
    mkdirSync(dirname(summaryOutPath), { recursive: true })
    writeFileSync(summaryOutPath, JSON.stringify(summary, null, 2) + '\n', 'utf8')
  }
}

main().catch((err) => {
  console.error(err)
  process.exit(1)
})
