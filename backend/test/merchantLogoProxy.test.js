import test from 'node:test';
import assert from 'node:assert/strict';
import {
  fetchProxiedLogoImage,
  isPrivateOrReservedIp,
  sniffRasterImageMime,
  validateProxyTargetUrl
} from '../src/lib/logoProxy.js';

const PNG_HEADER = Buffer.from([
  0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a,
  0x00, 0x00, 0x00, 0x0d, 0x49, 0x48, 0x44, 0x52
]);

test('isPrivateOrReservedIp blocks loopback, RFC1918, metadata, and ULA addresses', () => {
  for (const blocked of [
    '127.0.0.1',
    '10.0.0.5',
    '172.16.0.1',
    '192.168.1.10',
    '169.254.169.254',
    '100.64.0.1',
    '0.0.0.0',
    '::1',
    '::ffff:127.0.0.1',
    'fe80::1',
    'fc00::1'
  ]) {
    assert.equal(isPrivateOrReservedIp(blocked), true, `Expected ${blocked} to be blocked`);
  }

  for (const allowed of ['8.8.8.8', '1.1.1.1', '142.250.190.78', '2606:4700:4700::1111']) {
    assert.equal(isPrivateOrReservedIp(allowed), false, `Expected ${allowed} to be allowed`);
  }
});

test('validateProxyTargetUrl rejects non-http schemes, localhost, and private DNS targets', async () => {
  const fileRes = await validateProxyTargetUrl('file:///etc/passwd');
  assert.equal(fileRes.valid, false);
  assert.equal(fileRes.status, 400);

  const localRes = await validateProxyTargetUrl('http://localhost:5008/api/health');
  assert.equal(localRes.valid, false);
  assert.equal(localRes.status, 403);

  const privateDns = await validateProxyTargetUrl(
    'https://evil.example.com/logo.png',
    async () => [{ address: '192.168.1.50', family: 4 }]
  );
  assert.equal(privateDns.valid, false);
  assert.equal(privateDns.status, 403);

  const publicDns = await validateProxyTargetUrl(
    'https://www.google.com/s2/favicons?domain=chase.com&sz=128',
    async () => [{ address: '142.250.190.78', family: 4 }]
  );
  assert.equal(publicDns.valid, true);
});

test('fetchProxiedLogoImage validates redirects against SSRF and proxies valid PNG images', async () => {
  // Redirect to internal IP must be rejected
  const ssrfRedirect = await fetchProxiedLogoImage('https://logos.example.com/start.png', {
    lookupFn: async (host) =>
      host === 'logos.example.com'
        ? [{ address: '93.184.216.34', family: 4 }]
        : [{ address: '127.0.0.1', family: 4 }],
    fetchImpl: async () =>
      new Response(null, {
        status: 302,
        headers: { location: 'http://169.254.169.254/latest/meta-data/' }
      })
  });
  assert.equal(ssrfRedirect.ok, false);
  assert.equal(ssrfRedirect.status, 403);

  // Valid PNG response succeeds
  const validPng = await fetchProxiedLogoImage('https://www.google.com/s2/favicons?domain=chase.com&sz=128', {
    lookupFn: async () => [{ address: '142.250.190.78', family: 4 }],
    fetchImpl: async () =>
      new Response(PNG_HEADER, {
        status: 200,
        headers: { 'content-type': 'image/png' }
      })
  });
  assert.equal(validPng.ok, true);
  assert.equal(validPng.contentType, 'image/png');
  assert.deepEqual(validPng.buffer, PNG_HEADER);

  // SVG/HTML payloads rejected with 415 so Skia never receives undecodable payloads
  const svgRejected = await fetchProxiedLogoImage('https://logos.example.com/bad.svg', {
    lookupFn: async () => [{ address: '93.184.216.34', family: 4 }],
    fetchImpl: async () =>
      new Response('<svg xmlns="http://www.w3.org/2000/svg"></svg>', {
        status: 200,
        headers: { 'content-type': 'image/svg+xml' }
      })
  });
  assert.equal(svgRejected.ok, false);
  assert.equal(svgRejected.status, 415);

  // HTML/SVG masquerading with a spoofed image/png Content-Type must also be rejected
  const spoofedPng = await fetchProxiedLogoImage('https://logos.example.com/spoofed.png', {
    lookupFn: async () => [{ address: '93.184.216.34', family: 4 }],
    fetchImpl: async () =>
      new Response('<html><body>Not actually a PNG</body></html>', {
        status: 200,
        headers: { 'content-type': 'image/png' }
      })
  });
  assert.equal(spoofedPng.ok, false);
  assert.equal(spoofedPng.status, 415);
  assert.equal(sniffRasterImageMime(PNG_HEADER), 'image/png');
});
