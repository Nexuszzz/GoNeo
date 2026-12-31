/**
 * Server ringan untuk laptop atau VPS. Di Vercel file ini tidak dipakai (lihat vercel.json).
 * Hanya melayani halaman nonton dan dua endpoint token; video berjalan langsung lewat LiveKit.
 */
import { readFile } from 'node:fs/promises'
import { createServer } from 'node:http'
import { BATAS_BODY_TANYA, tanganiLive, tanganiMasuk, tanganiMulai, tanganiTanya } from './lib/http.js'
import { kedaluwarsa, konfigurasi } from './lib/siaran.js'

const port = Number(process.env.PORT || 8090)
const host = process.env.SIARAN_HOST || '127.0.0.1'
const akar = new URL('./public/', import.meta.url)
const vercel = JSON.parse(await readFile(new URL('./vercel.json', import.meta.url), 'utf8'))
const headerAman = Object.fromEntries(vercel.headers[0].headers.map((h) => [h.key, h.value]))
const berkas = {
  '/': ['index.html', 'text/html; charset=utf-8'],
  '/nonton.js': ['nonton.js', 'text/javascript; charset=utf-8'],
  '/tampilan.js': ['tampilan.js', 'text/javascript; charset=utf-8'],
  '/nonton.css': ['nonton.css', 'text/css; charset=utf-8'],
  '/vendor/livekit-client.esm.mjs': ['vendor/livekit-client.esm.mjs', 'text/javascript; charset=utf-8'],
}
const api = { '/api/mulai': tanganiMulai, '/api/masuk': tanganiMasuk, '/api/tanya': tanganiTanya, '/api/live': tanganiLive }

async function bacaBody(req, batas) {
  const potongan = []
  let ukuran = 0
  for await (const p of req) {
    ukuran += p.length
    if (ukuran > batas) return null
    potongan.push(p)
  }
  return Buffer.concat(potongan)
}

const server = createServer(async (req, res) => {
  const kirim = (status, isi, header = {}) => res.writeHead(status, { ...headerAman, ...header }).end(isi)
  try {
    const percayaProxy = process.env.SIARAN_DI_BALIK_PROXY === '1'
    const skema = percayaProxy && req.headers['x-forwarded-proto'] === 'https' ? 'https' : 'http'
    const url = new URL(req.url, `${skema}://${req.headers.host || `${host}:${port}`}`)
    const kerja = api[url.pathname]
    if (kerja) {
      if (req.method !== 'POST') return kirim(405, 'Gunakan POST', { Allow: 'POST' })
      const body = await bacaBody(req, url.pathname === '/api/tanya' ? BATAS_BODY_TANYA : 8192)
      if (body === null) return kirim(413, 'Permintaan terlalu besar', { Connection: 'close' })
      const headers = new Headers()
      for (const nama of ['authorization', 'content-type', 'x-forwarded-for']) {
        if (typeof req.headers[nama] === 'string') headers.set(nama, req.headers[nama])
      }
      headers.set('x-siaran-alamat-soket', req.socket.remoteAddress || '')
      const hasil = await kerja(new Request(url, { method: 'POST', headers, body }))
      return kirim(hasil.status, await hasil.text(), Object.fromEntries(hasil.headers))
    }
    if (req.method !== 'GET' && req.method !== 'HEAD') return kirim(405, 'Gunakan GET', { Allow: 'GET, HEAD' })
    const sesi = /^\/s\/([^/]+)$/.exec(url.pathname)
    const tujuan = sesi && kedaluwarsa(sesi[1]) !== null ? berkas['/'] : berkas[url.pathname]
    if (!tujuan) return kirim(404, 'Halaman tidak ditemukan', { 'Content-Type': 'text/plain; charset=utf-8' })
    return kirim(200, await readFile(new URL(tujuan[0], akar)), { 'Content-Type': tujuan[1], 'Cache-Control': 'no-cache' })
  } catch (galat) {
    console.error('Permintaan gagal:', galat?.name)
    if (!res.headersSent) kirim(500, 'Server bermasalah')
  }
})

server.listen(port, host, () => {
  console.log(`Halaman nonton siap di http://${host}:${port}`)
  try { konfigurasi() } catch (galat) { console.warn(galat.message) }
})
