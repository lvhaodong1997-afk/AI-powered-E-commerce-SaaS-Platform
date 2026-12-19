import { readFileSync, writeFileSync } from 'node:fs'

const platformSpec = JSON.parse(readFileSync(new URL('tk-platform-openapi.json', import.meta.url), 'utf8'))
const outputFile = new URL('social-publishing.openapi.json', import.meta.url)
const paths = Object.fromEntries(Object.entries(platformSpec.paths)
  .filter(([path]) => /^\/admin-api\/tk\/open\/v1\/(youtube|facebook|instagram|\{platform\})\//.test(path)))
const components = { securitySchemes: {} }
const tags = new Set()

function includeReferences(value) {
  if (!value || typeof value !== 'object') return
  for (const [key, child] of Object.entries(value)) {
    if (key === '$ref') {
      const [, group, name] = child.match(/^#\/components\/([^/]+)\/([^/]+)$/) ?? []
      const component = platformSpec.components[group]?.[name]
      if (!component) throw new Error(`Unsupported reference: ${child}`)
      components[group] ??= {}
      if (!(name in components[group])) {
        components[group][name] = component
        includeReferences(component)
      }
    } else if (key === 'security') {
      for (const requirement of child) {
        for (const name of Object.keys(requirement)) {
          const scheme = platformSpec.components.securitySchemes[name]
          if (!scheme) throw new Error(`Missing security scheme: ${name}`)
          components.securitySchemes[name] = scheme
        }
      }
    } else if (key === 'tags') {
      for (const tag of child) tags.add(tag)
    } else includeReferences(child)
  }
}

includeReferences(paths)
const spec = {
  openapi: platformSpec.openapi,
  info: {
    title: 'ClipForge Social Publishing Partner API',
    version: '1.0.0',
    description: 'YouTube, Facebook Page and Instagram professional account integration. Confirm endpoint availability and approvals with ClipForge before production use.'
  },
  servers: [{ url: 'https://tkassetplant.fnn.net.cn', description: 'Confirm the approved integration origin with ClipForge.' }],
  tags: platformSpec.tags.filter(({ name }) => tags.has(name)),
  paths,
  components
}

const output = JSON.stringify(spec, null, 2) + '\n'
if (process.argv.includes('--check')) {
  if (readFileSync(outputFile, 'utf8').replace(/\r\n/g, '\n') !== output) throw new Error('Social publishing OpenAPI is out of date')
} else writeFileSync(outputFile, output)
