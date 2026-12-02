import { constants, openSync, fstatSync, closeSync, realpathSync, createReadStream } from 'node:fs'
import path from 'node:path'

export const mediaNamePattern = /^[a-z0-9]+(?:-[a-z0-9]+)*\.(?:mp4|png|jpg|webp)$/

export function byteRange(value, size) {
  if (value === undefined) return { start: 0, end: size - 1, partial: false }
  const match = /^bytes=(\d*)-(\d*)$/.exec(value)
  if (!match || (!match[1] && !match[2])) return null
  const first = match[1] ? Number(match[1]) : null
  const last = match[2] ? Number(match[2]) : null
  if ([first, last].some(x => x !== null && (!Number.isSafeInteger(x) || x < 0))) return null
  const start = first === null ? Math.max(0, size - last) : first
  const end = first === null ? size - 1 : Math.min(last ?? size - 1, size - 1)
  return start <= end && start < size ? { start, end, partial: true } : null
}

// Call only after current proposal authorization and its media manifest have passed.
export function serveProposalMedia(request, response, { directory, slug, name, headers }) {
  let fd
  try {
    if (!mediaNamePattern.test(name)) throw new Error('INVALID_MEDIA')
    const root = realpathSync(directory)
    const file = realpathSync(path.join(root, slug, name))
    if (path.dirname(file) !== path.join(root, slug)) throw new Error('INVALID_MEDIA')
    fd = openSync(file, constants.O_RDONLY | constants.O_NOFOLLOW)
    const stat = fstatSync(fd)
    if (!stat.isFile() || stat.size < 1) throw new Error('INVALID_MEDIA')
    const range = byteRange(request.headers.range, stat.size)
    if (!range) {
      closeSync(fd); fd = undefined
      response.writeHead(416, { ...headers, 'Content-Range': `bytes */${stat.size}` })
      response.end()
      return
    }
    const type = { '.mp4': 'video/mp4', '.png': 'image/png', '.jpg': 'image/jpeg', '.webp': 'image/webp' }[path.extname(name)]
    response.writeHead(range.partial ? 206 : 200, { ...headers,
      'Content-Type': type, 'Content-Length': range.end - range.start + 1,
      'Accept-Ranges': 'bytes', 'Cross-Origin-Resource-Policy': 'same-origin',
      ...(range.partial ? { 'Content-Range': `bytes ${range.start}-${range.end}/${stat.size}` } : {}),
    })
    if (request.method === 'HEAD') { closeSync(fd); response.end(); return }
    const stream = createReadStream(file, { fd, autoClose: true, start: range.start, end: range.end })
    stream.on('error', () => response.destroy())
    response.on('close', () => stream.destroy())
    stream.pipe(response)
  } catch {
    if (fd !== undefined) closeSync(fd)
    response.writeHead(404, { ...headers, 'Content-Type': 'application/json' })
    response.end(request.method === 'HEAD' ? undefined : JSON.stringify({ error: 'NOT_FOUND' }))
  }
}
