import dns from 'dns/promises';
import net from 'net';

const ALLOWED_IMAGE_MIME_TYPES = new Set([
  'image/png',
  'image/jpeg',
  'image/jpg',
  'image/webp',
  'image/gif',
  'image/bmp'
]);

const DEFAULT_MAX_BYTES = 1024 * 1024; // 1 MB
const DEFAULT_TIMEOUT_MS = 6000;
const DEFAULT_MAX_REDIRECTS = 3;

function isPrivateIpv4(ip) {
  const parts = ip.split('.').map((p) => Number(p));
  if (parts.length !== 4 || parts.some((n) => !Number.isInteger(n) || n < 0 || n > 255)) {
    return true;
  }
  const [a, b] = parts;
  if (a === 0 || a === 10 || a === 127) return true;
  if (a === 100 && b >= 64 && b <= 127) return true; // CGNAT 100.64.0.0/10
  if (a === 169 && b === 254) return true; // Link-local / metadata 169.254.0.0/16
  if (a === 172 && b >= 16 && b <= 31) return true; // RFC1918
  if (a === 192 && b === 0 && parts[2] === 0) return true; // 192.0.0.0/24
  if (a === 192 && b === 168) return true; // RFC1918
  if (a === 198 && (b === 18 || b === 19)) return true; // Benchmarking
  if (a >= 224) return true; // Multicast & reserved
  return false;
}

export function isPrivateOrReservedIp(rawIp) {
  const ip = String(rawIp || '').trim().replace(/^\[|\]$/g, '').toLowerCase();
  const version = net.isIP(ip);
  if (version === 4) return isPrivateIpv4(ip);
  if (version === 6) {
    if (ip === '::' || ip === '::1') return true;
    // IPv4-mapped IPv6 e.g. ::ffff:127.0.0.1 or ::ffff:7f00:1
    if (ip.startsWith('::ffff:')) {
      const mapped = ip.slice('::ffff:'.length);
      if (net.isIP(mapped) === 4) return isPrivateIpv4(mapped);
      const hexParts = mapped.split(':');
      if (hexParts.length === 2) {
        const hi = parseInt(hexParts[0], 16);
        const lo = parseInt(hexParts[1], 16);
        if (!Number.isNaN(hi) && !Number.isNaN(lo)) {
          const ipv4 = `${(hi >> 8) & 0xff}.${hi & 0xff}.${(lo >> 8) & 0xff}.${lo & 0xff}`;
          return isPrivateIpv4(ipv4);
        }
      }
      return true;
    }
    const firstHextet = parseInt(ip.split(':')[0] || '0', 16);
    if ((firstHextet & 0xfe00) === 0xfc00) return true; // fc00::/7 ULA
    if ((firstHextet & 0xffc0) === 0xfe80) return true; // fe80::/10 link-local
    if ((firstHextet & 0xff00) === 0xff00) return true; // ff00::/8 multicast
    return false;
  }
  return true;
}

export function sniffRasterImageMime(buffer) {
  if (!Buffer.isBuffer(buffer) || buffer.length < 12) return null;
  // PNG: 89 50 4E 47 0D 0A 1A 0A
  if (
    buffer[0] === 0x89 &&
    buffer[1] === 0x50 &&
    buffer[2] === 0x4e &&
    buffer[3] === 0x47
  ) {
    return 'image/png';
  }
  // JPEG: FF D8 FF
  if (buffer[0] === 0xff && buffer[1] === 0xd8 && buffer[2] === 0xff) {
    return 'image/jpeg';
  }
  // GIF: GIF87a / GIF89a
  if (buffer[0] === 0x47 && buffer[1] === 0x49 && buffer[2] === 0x46 && buffer[3] === 0x38) {
    return 'image/gif';
  }
  // WebP: RIFF....WEBP
  if (
    buffer[0] === 0x52 &&
    buffer[1] === 0x49 &&
    buffer[2] === 0x46 &&
    buffer[3] === 0x46 &&
    buffer[8] === 0x57 &&
    buffer[9] === 0x45 &&
    buffer[10] === 0x42 &&
    buffer[11] === 0x50
  ) {
    return 'image/webp';
  }
  // BMP: BM
  if (buffer[0] === 0x42 && buffer[1] === 0x4d) {
    return 'image/bmp';
  }
  return null;
}

export async function validateProxyTargetUrl(rawUrl, lookupFn = dns.lookup) {
  const trimmed = String(rawUrl || '').trim();
  if (!trimmed || trimmed.length > 2048) {
    return { valid: false, status: 400, error: 'A valid logo URL is required.' };
  }

  let parsed;
  try {
    parsed = new URL(trimmed);
  } catch {
    return { valid: false, status: 400, error: 'Logo URL is invalid.' };
  }

  if (parsed.protocol !== 'https:' && parsed.protocol !== 'http:') {
    return { valid: false, status: 400, error: 'Only http:// and https:// URLs are allowed.' };
  }
  if (parsed.username || parsed.password) {
    return { valid: false, status: 400, error: 'Embedded URL credentials are not allowed.' };
  }

  const host = parsed.hostname.toLowerCase().replace(/^\[|\]$/g, '');
  if (
    !host ||
    host === 'localhost' ||
    host.endsWith('.localhost') ||
    host.endsWith('.local') ||
    host.endsWith('.internal')
  ) {
    return { valid: false, status: 403, error: 'Target host is not allowed.' };
  }

  if (net.isIP(host)) {
    if (isPrivateOrReservedIp(host)) {
      return { valid: false, status: 403, error: 'Private or reserved IP targets are not allowed.' };
    }
    return { valid: true, url: parsed.toString() };
  }

  let resolved;
  try {
    resolved = await lookupFn(host, { all: true, verbatim: true });
  } catch {
    return { valid: false, status: 502, error: 'Failed to resolve target host.' };
  }

  if (!Array.isArray(resolved) || resolved.length === 0) {
    return { valid: false, status: 502, error: 'Target host did not resolve.' };
  }
  for (const entry of resolved) {
    if (isPrivateOrReservedIp(entry?.address)) {
      return { valid: false, status: 403, error: 'Target host resolves to a restricted address.' };
    }
  }

  return { valid: true, url: parsed.toString() };
}

async function readLimitedBuffer(response, maxBytes) {
  const contentLength = Number(response.headers.get('content-length'));
  if (Number.isFinite(contentLength) && contentLength > maxBytes) {
    return null;
  }

  if (!response.body || typeof response.body.getReader !== 'function') {
    const ab = await response.arrayBuffer();
    if (ab.byteLength > maxBytes) return null;
    return Buffer.from(ab);
  }

  const reader = response.body.getReader();
  const chunks = [];
  let total = 0;
  try {
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      const chunk = Buffer.from(value);
      total += chunk.length;
      if (total > maxBytes) {
        await reader.cancel().catch(() => {});
        return null;
      }
      chunks.push(chunk);
    }
  } finally {
    reader.releaseLock();
  }
  return Buffer.concat(chunks, total);
}

export async function fetchProxiedLogoImage(
  rawUrl,
  {
    fetchImpl = fetch,
    lookupFn = dns.lookup,
    maxRedirects = DEFAULT_MAX_REDIRECTS,
    maxBytes = DEFAULT_MAX_BYTES,
    timeoutMs = DEFAULT_TIMEOUT_MS
  } = {}
) {
  let currentUrl = rawUrl;
  for (let hop = 0; hop <= maxRedirects; hop += 1) {
    const validation = await validateProxyTargetUrl(currentUrl, lookupFn);
    if (!validation.valid) {
      return { ok: false, status: validation.status, error: validation.error };
    }

    let response;
    try {
      response = await fetchImpl(validation.url, {
        method: 'GET',
        redirect: 'manual',
        signal: AbortSignal.timeout(timeoutMs),
        headers: {
          Accept: 'image/png,image/jpeg,image/webp,image/gif,image/bmp,*/*;q=0.5',
          'User-Agent': 'OrbitMoney-LogoProxy/1.0'
        }
      });
    } catch {
      return { ok: false, status: 502, error: 'Upstream logo fetch failed.' };
    }

    if (response.status >= 300 && response.status < 400) {
      const location = response.headers.get('location');
      if (!location || hop === maxRedirects) {
        return { ok: false, status: 502, error: 'Too many redirects while fetching logo.' };
      }
      try {
        currentUrl = new URL(location, validation.url).toString();
      } catch {
        return { ok: false, status: 502, error: 'Invalid redirect target.' };
      }
      continue;
    }

    if (response.status === 404 || response.status === 410) {
      return { ok: false, status: 404, error: 'Logo not found.' };
    }
    if (!response.ok) {
      return { ok: false, status: 502, error: `Upstream returned HTTP ${response.status}.` };
    }

    const buffer = await readLimitedBuffer(response, maxBytes);
    if (!buffer) {
      return { ok: false, status: 413, error: 'Logo exceeds maximum allowed size.' };
    }
    if (buffer.length === 0) {
      return { ok: false, status: 404, error: 'Upstream returned an empty logo.' };
    }

    const declaredMime = String(response.headers.get('content-type') || '')
      .split(';')[0]
      .trim()
      .toLowerCase();
    const sniffedMime = sniffRasterImageMime(buffer);
    const resolvedMime = sniffedMime || (ALLOWED_IMAGE_MIME_TYPES.has(declaredMime) ? declaredMime : null);

    if (!resolvedMime) {
      return { ok: false, status: 415, error: 'Unsupported logo image format.' };
    }

    return {
      ok: true,
      status: 200,
      buffer,
      contentType: resolvedMime === 'image/jpg' ? 'image/jpeg' : resolvedMime
    };
  }

  return { ok: false, status: 502, error: 'Logo proxy redirect limit exceeded.' };
}
