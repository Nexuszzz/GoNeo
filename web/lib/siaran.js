/**
 * Logika siaran: sesi, PIN, dan token LiveKit. Tanpa database.
 *
 * - ID sesi memuat waktu kedaluwarsa + 50 bit acak, jadi link tidak bisa ditebak.
 * - PIN dihitung dari ID memakai HMAC, jadi server tidak perlu menyimpannya.
 * - Penonton hanya mendapat izin menonton: tidak bisa mengirim video, suara, maupun data.
 */
import { createHash, createHmac, randomBytes, randomInt, timingSafeEqual } from 'node:crypto'

export const LAMA_SESI_DETIK = 6 * 60 * 60
export const IDENTITAS_PILOT = 'pilot'
const HURUF = 'abcdefghjkmnpqrstvwxyz23456789'
const POLA_ID = /^([0-9a-z]{6,8})-([a-hjkmnp-tv-z2-9]{10})$/

export class GalatSiaran extends Error {
  constructor(status, pesan) {
    super(pesan)
    this.status = status
  }
}

/** Membaca konfigurasi server; melempar galat yang jelas bila ada yang belum diisi. */
export function konfigurasi(env = process.env) {
  const baca = (nama) => (env[nama] || '').replace(/[\r\n]+/g, '').trim()
  const cfg = {
    url: baca('LIVEKIT_URL'),
    kunci: baca('LIVEKIT_API_KEY'),
    rahasia: baca('LIVEKIT_API_SECRET'),
    pilot: baca('SIARAN_KUNCI_PILOT'),
    alamat: baca('SIARAN_ALAMAT').replace(/\/+$/, ''),
  }
  const kurang = []
  if (!/^wss?:\/\/[^\s/]+/.test(cfg.url)) kurang.push('LIVEKIT_URL')
  if (!cfg.kunci) kurang.push('LIVEKIT_API_KEY')
  if (cfg.rahasia.length < 32) kurang.push('LIVEKIT_API_SECRET (minimal 32 karakter)')
  if (cfg.pilot.length < 12) kurang.push('SIARAN_KUNCI_PILOT (minimal 12 karakter)')
  if (kurang.length) throw new GalatSiaran(503, `Server siaran belum siap. Isi: ${kurang.join(', ')}.`)
  return cfg
}

/** Membandingkan dua teks tanpa membocorkan posisi karakter yang salah lewat waktu proses. */
export function sama(a, b) {
  const ringkas = (teks) => createHash('sha256').update(String(teks)).digest()
  return timingSafeEqual(ringkas(a), ringkas(b))
}

export function buatId(sekarangDetik) {
  let acak = ''
  for (let i = 0; i < 10; i++) acak += HURUF[randomInt(HURUF.length)]
  return `${(sekarangDetik + LAMA_SESI_DETIK).toString(36)}-${acak}`
}

/** Mengembalikan waktu kedaluwarsa (detik), atau null bila ID tidak berbentuk benar. */
export function kedaluwarsa(id) {
  const cocok = POLA_ID.exec(typeof id === 'string' ? id : '')
  return cocok ? parseInt(cocok[1], 36) : null
}

export function pinUntuk(id, rahasia) {
  const angka = createHmac('sha256', rahasia).update(`siaran-pin:${id}`).digest().readUInt32BE(0)
  return String(angka % 1_000_000).padStart(6, '0')
}

export function tokenLiveKit(cfg, { identitas, nama, ruang, izin, sekarang, sampai }) {
  const kode = (objek) => Buffer.from(JSON.stringify(objek)).toString('base64url')
  const isi = `${kode({ alg: 'HS256', typ: 'JWT' })}.${kode({
    iss: cfg.kunci,
    sub: identitas,
    name: nama,
    nbf: sekarang - 30,
    exp: sampai,
    video: { room: ruang, roomJoin: true, ...izin },
  })}`
  return `${isi}.${createHmac('sha256', cfg.rahasia).update(isi).digest('base64url')}`
}

const ruangUntuk = (id) => `siaran-${id}`

/** Dipanggil aplikasi pilot: membuka sesi baru. */
export function mulaiSiaran(cfg, { kunciPilot, alamat, sekarang }) {
  if (!sama(kunciPilot, cfg.pilot)) throw new GalatSiaran(401, 'Kunci pilot salah.')
  const id = buatId(sekarang)
  const sampai = sekarang + LAMA_SESI_DETIK
  return {
    id,
    pin: pinUntuk(id, cfg.rahasia),
    tautan: `${cfg.alamat || alamat}/s/${id}`,
    url: cfg.url,
    token: tokenLiveKit(cfg, {
      identitas: IDENTITAS_PILOT,
      nama: 'Pilot',
      ruang: ruangUntuk(id),
      izin: { canPublish: true, canPublishData: true, canSubscribe: false },
      sekarang,
      sampai,
    }),
    berakhir: sampai,
    // Durasi, bukan jam, supaya aplikasi tidak bergantung pada ketepatan jam HP.
    lama: LAMA_SESI_DETIK,
  }
}

export function rapikanNama(nama) {
  const bersih = String(nama ?? '')
    .replace(/[\p{C}<>]/gu, '')
    .replace(/\s+/g, ' ')
    .trim()
  return [...bersih].slice(0, 24).join('') || 'Penonton'
}

/** Dipanggil halaman nonton: menukar PIN dengan token khusus menonton. */
export function masukSiaran(cfg, { id, pin, nama, sekarang }) {
  const sampai = kedaluwarsa(id)
  if (sampai === null) throw new GalatSiaran(404, 'Link siaran tidak dikenali.')
  // Batas atas menolak ID karangan yang mengaku berlaku lebih lama dari satu sesi.
  if (sekarang >= sampai || sampai > sekarang + LAMA_SESI_DETIK + 60) {
    throw new GalatSiaran(410, 'Link siaran ini sudah berakhir. Minta link baru ke pilot.')
  }
  if (!sama(String(pin ?? '').replace(/\D/g, ''), pinUntuk(id, cfg.rahasia))) {
    throw new GalatSiaran(401, 'PIN salah.')
  }
  return {
    url: cfg.url,
    token: tokenLiveKit(cfg, {
      identitas: `penonton-${randomBytes(6).toString('hex')}`,
      nama: rapikanNama(nama),
      ruang: ruangUntuk(id),
      izin: { canPublish: false, canPublishData: false, canSubscribe: true },
      sekarang,
      sampai,
    }),
    berakhir: sampai,
  }
}

/** Pembatas percobaan di memori: cukup untuk menahan tebak-tebakan PIN pada satu server. */
export class Pembatas {
  constructor(maksimum, jendelaMs = 10 * 60 * 1000) {
    this.maksimum = maksimum
    this.jendelaMs = jendelaMs
    this.catatan = new Map()
  }
  /** @returns detik yang harus ditunggu, atau 0 bila boleh mencoba. */
  tunggu(kunci, sekarangMs) {
    const c = this.catatan.get(kunci)
    if (!c || sekarangMs >= c.sampai) return 0
    return c.jumlah >= this.maksimum ? Math.ceil((c.sampai - sekarangMs) / 1000) : 0
  }
  gagal(kunci, sekarangMs) {
    const c = this.catatan.get(kunci)
    if (c && sekarangMs < c.sampai) c.jumlah++
    else {
      if (this.catatan.size >= 5000) {
        for (const [k, v] of this.catatan) if (sekarangMs >= v.sampai) this.catatan.delete(k)
        if (this.catatan.size >= 5000) this.catatan.delete(this.catatan.keys().next().value)
      }
      this.catatan.set(kunci, { jumlah: 1, sampai: sekarangMs + this.jendelaMs })
    }
  }
  berhasil(kunci) {
    this.catatan.delete(kunci)
  }
}
