#!/usr/bin/env node
/**
 * 配置元数据完整性门禁。
 *
 * 防止「源码新增了配置项，但配置参考生成器没抓到」：
 *  - 扫描 @ConfigurationProperties / @ConditionalOnProperty / @Value /
 *    Environment.getProperty / getRequiredProperty / containsProperty / defaults.put 的字面量键，
 *    以及 EnvironmentPostProcessor 中 static final String 形式的配置键常量。
 *  - 与 tools/generated/starter-config-metadata.json 交叉比对，缺失即失败。
 *
 * 这是启发式门禁：只做静态、保守的匹配，不解析复杂运行时拼接；它不能替代
 * spring-boot-configuration-processor 的精确元数据。
 */
import { readFile, readdir } from 'node:fs/promises'
import { existsSync } from 'node:fs'
import { resolve, join, sep } from 'node:path'

const root = resolve(import.meta.dirname, '..')
const metaPath = resolve(root, 'tools', 'generated', 'starter-config-metadata.json')
if (!existsSync(metaPath)) {
  console.error(`✖ 未找到配置元数据：${metaPath}`)
  process.exit(1)
}
const metadata = JSON.parse(await readFile(metaPath, 'utf8'))
const known = new Set()
for (const mod of Object.values(metadata.modules ?? {})) {
  for (const e of [...(mod.configurationProperties ?? []), ...(mod.standardHostProperties ?? [])]) known.add(e.key)
}

const moduleDirs = (await readdir(root, { withFileTypes: true }))
  .filter((e) => e.isDirectory() && e.name.startsWith('ypbin-starter-') && existsSync(join(root, e.name, 'pom.xml')))
  .map((e) => e.name)
  .sort()

const found = new Map()
function isConfigKey(key) {
  if (!key || key.includes('${') || key.includes('<') || key.includes('*')) return false
  const parts = key.split('.')
  return parts.length >= 2
    && parts.every((p) => /^[A-Za-z_][A-Za-z0-9_-]*$/.test(p))
    && (key.startsWith('ypbin.') || key.startsWith('spring.') || key.startsWith('management.')
      || key.startsWith('sa-token.') || key.startsWith('mybatis-plus.') || key.startsWith('mail.')
      || key.startsWith('sms.') || key.startsWith('info.') || key.startsWith('nacos.')
      || key.startsWith('resilience4j.'))
}
function add(key, source) {
  if (!isConfigKey(key)) return
  if (!found.has(key)) found.set(key, source)
}

async function walk(dir) {
  const out = []
  for (const e of await readdir(dir, { withFileTypes: true })) {
    const full = join(dir, e.name)
    if (e.isDirectory()) out.push(...await walk(full))
    else if (e.name.endsWith('.java')) out.push(full)
  }
  return out
}

const STRING_CONST = /static\s+final\s+String\s+([A-Za-z_$][\w$]*)\s*=\s*"([^"]+)"/g

for (const mod of moduleDirs) {
  const src = join(root, mod, 'src', 'main', 'java')
  if (!existsSync(src)) continue
  for (const file of await walk(src)) {
    const content = await readFile(file, 'utf8')
    const rel = file.slice(root.length + 1).split(sep).join('/')
    // @ConditionalOnProperty
    for (const m of content.matchAll(/@ConditionalOnProperty\s*\(([\s\S]*?)\)/g)) {
      const body = m[1]
      let prefix = body.match(/prefix\s*=\s*"([^"]+)"/)?.[1]
      if (!prefix) {
        const ref = body.match(/prefix\s*=\s*([A-Za-z_$][\w$]*)\b/)?.[1]
        if (ref) {
          const cm = content.match(new RegExp(`static\\s+final\\s+String\\s+${ref}\\s*=\\s*"([^"]+)"`))
          prefix = cm?.[1]
        }
      }
      const nm = body.match(/(?:name|value)\s*=\s*(?:"([^"]*)"|\{([^}]*)\})/)
      if (!prefix || !nm) continue
      const names = nm[1] ? [nm[1]] : [...nm[2].matchAll(/"([^"]+)"/g)].map((x) => x[1])
      if (prefix.split('.').length >= 2) for (const n of names) add(`${prefix}.${n}`, `${rel} (@ConditionalOnProperty)`)
    }
    // @Value("${ypbin.x}")
    for (const m of content.matchAll(/@Value\s*\(\s*"\$\{([^}:]+)(?::[^}]*)?\}\s*"/g)) add(m[1], `${rel} (@Value)`)
    // Environment calls
    for (const m of content.matchAll(/\.(?:getProperty|getRequiredProperty|containsProperty)\s*\(\s*"([^"]+)"/g)) add(m[1], `${rel} (Environment)`)
    // MapPropertySource put / putIfAbsent only in environment post processors (mail.smtp.* are JavaMail props, not config keys)
    if (content.includes('EnvironmentPostProcessor')) {
      for (const m of content.matchAll(/\.(?:put|putIfAbsent)\s*\(\s*"([^"]+)"/g)) add(m[1], `${rel} (defaults)`)
    }
    // String constants that look like config keys: only scan files that read/default/annotate config
    // (environment post-processors / @Value / Environment / @ConditionalOnProperty), not arbitrary PREFIX constants.
    const looksLikeConfigReader =
      content.includes('EnvironmentPostProcessor') ||
      content.includes('@Value') ||
      content.includes('@ConditionalOnProperty') ||
      /\.(?:getProperty|getRequiredProperty|containsProperty)\s*\(/.test(content) ||
      /\.putIfAbsent\s*\(/.test(content)
    if (looksLikeConfigReader) {
      for (const m of content.matchAll(STRING_CONST)) {
        const key = m[2]
        // full keys only; ignore pure prefixes (e.g. spring.ai.openai.chat.options.stream-options)
        if (key.split('.').length >= 4 && !/^spring.ai.openai.chat.options.stream-options$/.test(key)) add(key, `${rel} (constant)`)
      }
    }
  }
}

const missing = [...found].filter(([k]) => !known.has(k)).sort(([a], [b]) => a.localeCompare(b))
if (missing.length) {
  console.error(`✖ 检测到源码配置键未进入 starter-config-metadata.json（${missing.length} 项）：`)
  for (const [k, src] of missing.slice(0, 100)) console.error(`  - ${k}  ← ${src}`)
  if (missing.length > 100) console.error(`  ... 还有 ${missing.length - 100} 项`)
  console.error('请把项加入 tools/config-metadata-extras.json 的 standardHostProperties，或让 exporter 支持该配置形式。')
  process.exit(1)
}
console.log(`✓ 配置元数据完整性检查通过：${found.size} 个源码配置键均已被元数据覆盖。`)
