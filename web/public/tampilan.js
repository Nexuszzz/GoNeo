/** Logika tampilan murni (tanpa DOM) supaya bisa dites dengan node --test. */

export const BASI_MS = 3000

const MODE = { wifi: 'NEO 1 · WI-FI', o4: 'NEO 1 · RC-N3', tello: 'TELLO · SDK', 'tello-fpv': 'TELLO · FPV', demo: 'TANPA DRONE' }

const angka = (nilai, min, maks) =>
  typeof nilai === 'number' && Number.isFinite(nilai) ? Math.max(min, Math.min(maks, nilai)) : null

/** Memeriksa paket telemetri dari pilot. Mengembalikan null bila bukan paket yang dikenal. */
export function bacaTelemetri(byte) {
  if (!byte || byte.byteLength > 2048) return null
  let p
  try {
    p = JSON.parse(new TextDecoder().decode(byte))
  } catch {
    return null
  }
  if (!p || typeof p !== 'object' || p.v !== 1) return null
  const sumbu = Array.isArray(p.sumbu) ? p.sumbu : []
  return {
    mode: Object.hasOwn(MODE, p.mode) ? p.mode : 'wifi',
    video: p.video === true,
    fps: angka(p.fps, 0, 240),
    baterai: angka(p.baterai, 0, 100),
    tinggi: angka(p.tinggi, -1000, 10000),
    sumbu: [0, 1, 2, 3].map((i) => angka(sumbu[i], -1, 1) ?? 0),
    kontrol: p.kontrol === true,
    fase: ['menunggu', 'darat', 'terbang', 'mendarat'].includes(p.fase) ? p.fase : 'menunggu',
    perintah: typeof p.perintah === 'string' ? p.perintah.slice(0, 120) : '',
    orang: angka(p.orang, -1, 100),
    layar: p.layar !== false,
  }
}

export const namaMode = (mode) => (Object.hasOwn(MODE, mode) ? MODE[mode] : '')

export const namaFase = (fase) =>
  ({ menunggu: 'Menunggu drone', darat: 'Di darat', terbang: 'Terbang', mendarat: 'Mendarat' })[fase] ?? '—'

export function namaKontrol(t) {
  if (t.mode === 'o4') return 'Kendali di remote RC-N3'
  return t.kontrol ? 'Kontrol pilot aktif' : 'Kontrol pilot terkunci'
}

/**
 * Menentukan apa yang ditampilkan di atas video.
 * Gambar lama tidak pernah diberi label LANGSUNG.
 */
export function keadaan({ koneksi, pilotAda, pernahAda, adaVideo, usiaData, t }) {
  if (koneksi === 'putus') {
    return { lencana: 'TERPUTUS', nada: 'galat', judul: 'Koneksi terputus', isi: 'Periksa internet kamu, lalu muat ulang halaman ini.' }
  }
  if (koneksi === 'ulang') {
    return { lencana: 'MENYAMBUNG ULANG', nada: 'tunggu', judul: 'Menyambung ulang…', isi: 'Internet kamu sedang tidak stabil.' }
  }
  if (koneksi !== 'siap') return { lencana: 'MENYAMBUNG', nada: 'tunggu', judul: 'Menyambungkan…', isi: '' }
  if (!pilotAda) {
    return pernahAda
      ? { lencana: 'BERHENTI', nada: 'tunggu', judul: 'Siaran berhenti', isi: 'Pilot menghentikan siaran atau kehilangan sinyal. Halaman ini lanjut sendiri kalau pilot kembali.' }
      : { lencana: 'MENUNGGU', nada: 'tunggu', judul: 'Menunggu pilot', isi: 'Siaran belum dimulai. Biarkan halaman ini terbuka.' }
  }
  if (usiaData === null) return { lencana: 'MENUNGGU', nada: 'tunggu', judul: 'Menunggu data drone…', isi: '' }
  if (usiaData > BASI_MS) {
    return { lencana: 'TERTUNDA', nada: 'tunggu', judul: 'Sinyal pilot lemah', isi: `Data terakhir ${Math.round(usiaData / 1000)} detik lalu. Gambar di belakang bukan kondisi sekarang.` }
  }
  if (!t.layar) return { lencana: 'TERJEDA', nada: 'tunggu', judul: 'Pilot membuka aplikasi lain', isi: 'Video lanjut lagi saat pilot kembali ke layar kendali.' }
  if (t.mode !== 'demo' && !t.video) {
    return { lencana: 'TANPA VIDEO', nada: 'tunggu', judul: 'Menunggu video drone', isi: 'HP pilot belum menerima gambar dari drone.' }
  }
  if (!adaVideo) return { lencana: 'MEMUAT', nada: 'tunggu', judul: 'Memuat video…', isi: '' }
  return t.mode === 'demo'
    ? { lencana: 'SIMULATOR', nada: 'simulasi', judul: '', isi: '' }
    : { lencana: 'LANGSUNG', nada: 'langsung', judul: '', isi: '' }
}

/** Menambah riwayat hanya bila perintahnya berubah; menyimpan 4 yang terbaru. */
export function tambahRiwayat(daftar, perintah, jam) {
  if (!perintah || daftar[0]?.perintah === perintah) return daftar
  return [{ perintah, jam }, ...daftar].slice(0, 4)
}
