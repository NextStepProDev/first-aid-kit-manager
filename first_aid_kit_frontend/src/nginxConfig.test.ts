import { describe, it, expect } from 'vitest'

/**
 * nginx.conf lives outside src/, so it is read as raw text through import.meta.glob rather than
 * node:fs. A glob that matches nothing would make the assertions below pass while checking nothing,
 * hence the first test.
 */
const files = import.meta.glob('/nginx.conf', { query: '?raw', import: 'default', eager: true }) as Record<string, string>
const directives = (Object.values(files)[0] ?? '')
  .split('\n')
  .filter((line) => !/^\s*#/.test(line))
  .join('\n')

describe('nginx proxy to the API', () => {
  it('finds the config', () => {
    expect(directives).toContain('location /api/')
  })

  // Without a kept-alive upstream every proxied request opened a new connection that nginx closed
  // itself, holding a local port in TIME_WAIT for 60 s: ~470 req/s to the API, then 502 "Address not
  // available" (measured 2026-12-04 with this file in front of a real Spring Boot backend).
  it('keeps connections to the API alive and still re-resolves it', () => {
    expect(directives).toMatch(/upstream\s+fak_api\s*\{[^}]*\bkeepalive\s+\d+;[^}]*\bkeepalive_timeout\s+[1-4]s;/)
    expect(directives).toMatch(/upstream\s+fak_api\s*\{[^}]*\bzone\s+fak_api\b[^}]*\bresolver\s+127\.0\.0\.11\b[^}]*\bserver\s+api:8081\s+resolve;/)
  })

  it('proxies /api/ through that upstream over HTTP/1.1 with an empty Connection header', () => {
    const api = directives.match(/location \/api\/ \{([^}]*)\}/)?.[1] ?? ''
    expect(api).toMatch(/proxy_pass\s+http:\/\/fak_api;/)
    expect(api).toContain('proxy_http_version 1.1;')
    expect(api).toContain('proxy_set_header Connection "";')
  })
})
