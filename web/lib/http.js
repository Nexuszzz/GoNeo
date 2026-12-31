/** Pembungkus HTTP bersama untuk server.mjs (laptop/VPS) dan fungsi Vercel di api/. */
import { konfigurasiGemini, tanyaGemini } from './gemini.js'
import { izinLive, konfigurasiLive } from './live.js'
import { GalatSiaran, Pembatas, konfigurasi, masukSiaran, mulaiSiaran, sama } from './siaran.js'

const BATAS_BODY = 4096
/** Satu gambar dan paling lama 8 detik suara; di bawah batas 4,5 MB milik Vercel. */
export const BATAS_BODY_TANYA = 1_500_000
const pilotSalah = new Pembatas(10)
const pinPerAlamat = new Pembatas(8)
const pinPerSesi = new Pembatas(200)
/** Penahan biaya bila HP pilot mengirim tanpa henti: 60 pertanyaan per 10 menit. */
const jumlahTanya = new Pembatas(60)
const jumlahLive = new Pembatas(20)

function jawab(status, isi, tambahan = {}) {
  return new Response(JSON.stringify(isi), {
    status,
    headers: { 'Content-Type': 'application/json; charset=utf-8', 'Cache-Control': 'no-store', ...tambahan },
  })
}

/** x-forwarded-for hanya dipercaya di Vercel atau bila pemilik server menyatakan ada proxy di depannya. */
function alamatKlien(request) {
  const percayaProxy = process.env.VERCEL || process.env.SIARAN_DI_BALIK_PROXY === '1'
  const diteruskan = percayaProxy ? request.headers.get('x-forwarded-for')?.split(',')[0].trim() : ''
  return diteruskan || request.headers.get('x-siaran-alamat-soket') || 'tidak-diketahui'
}

async function bacaJson(request, batas = BATAS_BODY) {
  const teks = await request.text()
  if (teks.length > batas) throw new GalatSiaran(413, 'Permintaan terlalu besar.')
  if (!teks) return {}
  try {
    const isi = JSON.parse(teks)
    if (isi && typeof isi === 'object' && !Array.isArray(isi)) return isi
  } catch {}
  throw new GalatSiaran(400, 'Isi permintaan tidak terbaca.')
}

function tolakBilaPenuh(pembatas, kunci, sekarangMs) {
  const detik = pembatas.tunggu(kunci, sekarangMs)
  if (detik > 0) {
    const galat = new GalatSiaran(429, `Terlalu banyak percobaan. Coba lagi ${Math.ceil(detik / 60)} menit lagi.`)
    galat.tunggu = detik
    throw galat
  }
}

async function tangani(kerja) {
  try {
    return jawab(200, await kerja())
  } catch (galat) {
    if (galat instanceof GalatSiaran) {
      return jawab(galat.status, { error: galat.message }, galat.tunggu ? { 'Retry-After': String(galat.tunggu) } : {})
    }
    console.error('Siaran gagal diproses:', galat?.name)
    return jawab(500, { error: 'Server siaran bermasalah.' })
  }
}

const kunciDari = (request) => /^Bearer (.{1,256})$/.exec(request.headers.get('authorization') || '')?.[1] ?? ''

/** Hanya HP pilot. Penonton siaran tidak punya kunci ini. */
function wajibPilot(request, kini) {
  const cfg = konfigurasi()
  const asal = alamatKlien(request)
  tolakBilaPenuh(pilotSalah, asal, kini)
  if (!sama(kunciDari(request), cfg.pilot)) {
    pilotSalah.gagal(asal, kini)
    throw new GalatSiaran(401, 'Kunci pilot salah.')
  }
}

/** Izin sekali pakai untuk Gemini Live. */
export function tanganiLive(request) {
  return tangani(async () => {
    const kini = Date.now()
    wajibPilot(request, kini)
    const live = konfigurasiLive()
    tolakBilaPenuh(jumlahLive, 'pilot', kini)
    jumlahLive.gagal('pilot', kini)
    return izinLive(live, kini)
  })
}

/** Pertanyaan dari HP pilot. */
export function tanganiTanya(request) {
  return tangani(async () => {
    const kini = Date.now()
    wajibPilot(request, kini)
    const gemini = konfigurasiGemini()
    const isi = await bacaJson(request, BATAS_BODY_TANYA)
    tolakBilaPenuh(jumlahTanya, 'pilot', kini)
    jumlahTanya.gagal('pilot', kini)
    return tanyaGemini(gemini, isi)
  })
}

export function tanganiMulai(request) {
  return tangani(async () => {
    const cfg = konfigurasi()
    const kini = Date.now()
    const asal = alamatKlien(request)
    tolakBilaPenuh(pilotSalah, asal, kini)
    const kunciPilot = kunciDari(request)
    try {
      return mulaiSiaran(cfg, { kunciPilot, alamat: new URL(request.url).origin, sekarang: Math.floor(kini / 1000) })
    } catch (galat) {
      if (galat.status === 401) pilotSalah.gagal(asal, kini)
      throw galat
    }
  })
}

export function tanganiMasuk(request) {
  return tangani(async () => {
    const cfg = konfigurasi()
    const { id, pin, nama } = await bacaJson(request)
    const kini = Date.now()
    const kunciAlamat = `${alamatKlien(request)}|${id}`
    tolakBilaPenuh(pinPerAlamat, kunciAlamat, kini)
    tolakBilaPenuh(pinPerSesi, String(id), kini)
    try {
      const hasil = masukSiaran(cfg, { id, pin, nama, sekarang: Math.floor(kini / 1000) })
      pinPerAlamat.berhasil(kunciAlamat)
      return hasil
    } catch (galat) {
      if (galat.status === 401) {
        pinPerAlamat.gagal(kunciAlamat, kini)
        pinPerSesi.gagal(String(id), kini)
      }
      throw galat
    }
  })
}
