import { Room, RoomEvent, Track } from '/vendor/livekit-client.esm.mjs'
import { bacaTelemetri, keadaan, namaFase, namaKontrol, namaMode, tambahRiwayat } from '/tampilan.js'

const $ = (id) => document.getElementById(id)
const idSesi = /^\/s\/([0-9a-z-]+)$/.exec(location.pathname)?.[1] ?? ''
const KUNCI_SIMPAN = `siaran:${idSesi}`
const video = $('video')

let koneksi = 'awal'
let telemetri = null
let telemetriPada = null
let pernahAda = false
let riwayat = []
let ruang = null

const pilot = () => ruang?.remoteParticipants.get('pilot')

function tampilGalat(pesan) {
  $('galat').textContent = pesan
  $('galat').hidden = !pesan
}

const simpanan = {
  baca() { try { return JSON.parse(sessionStorage.getItem(KUNCI_SIMPAN)) } catch { return null } },
  tulis(isi) { try { sessionStorage.setItem(KUNCI_SIMPAN, JSON.stringify(isi)) } catch {} },
  hapus() { try { sessionStorage.removeItem(KUNCI_SIMPAN) } catch {} },
}

async function mintaToken(pin, nama) {
  let jawaban
  try {
    jawaban = await fetch('/api/masuk', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ id: idSesi, pin, nama }),
    })
  } catch {
    throw new Error('Server siaran tidak terjangkau. Periksa internet kamu.')
  }
  const isi = await jawaban.json().catch(() => ({}))
  if (!jawaban.ok) throw new Error(isi.error || 'Gagal masuk ke siaran.')
  return isi
}

async function sambung({ url, token }) {
  ruang = new Room({ adaptiveStream: false, dynacast: false })
  ruang
    .on(RoomEvent.TrackSubscribed, (track, _pub, peserta) => {
      if (peserta.identity === 'pilot' && track.kind === Track.Kind.Video) track.attach(video)
      gambar()
    })
    .on(RoomEvent.TrackUnsubscribed, (track) => { track.detach(video); gambar() })
    .on(RoomEvent.DataReceived, (isi, peserta, _jenis, topik) => {
      if (peserta?.identity !== 'pilot' || topik !== 'telemetri') return
      const baru = bacaTelemetri(isi)
      if (!baru) return
      telemetri = baru
      telemetriPada = performance.now()
      const jam = new Date().toLocaleTimeString('id-ID', { hour: '2-digit', minute: '2-digit', second: '2-digit' })
      riwayat = tambahRiwayat(riwayat, baru.perintah, jam)
      gambar()
    })
    .on(RoomEvent.ParticipantConnected, gambar)
    .on(RoomEvent.ParticipantDisconnected, gambar)
    .on(RoomEvent.Reconnecting, () => { koneksi = 'ulang'; gambar() })
    .on(RoomEvent.Reconnected, () => { koneksi = 'siap'; gambar() })
    .on(RoomEvent.Disconnected, () => { koneksi = 'putus'; gambar() })
  await ruang.connect(url, token)
  koneksi = 'siap'
}

function teks(id, isi) {
  if ($(id).textContent !== isi) $(id).textContent = isi
}

function stik(id, x, y) {
  $(id).setAttribute('transform', `translate(${(x * 37).toFixed(1)} ${(-y * 37).toFixed(1)})`)
}

function gambar() {
  if ($('layar-siaran').hidden) return
  const ada = !!pilot()
  if (ada) pernahAda = true
  const usiaData = telemetriPada === null ? null : performance.now() - telemetriPada
  const k = keadaan({ koneksi, pilotAda: ada, pernahAda, adaVideo: video.readyState >= 2 && video.videoWidth > 0, usiaData, t: telemetri })
  teks('lencana', k.lencana)
  $('lencana').dataset.nada = k.nada
  $('tabir').hidden = !k.judul
  $('tabir').classList.toggle('diam', k.nada === 'galat' || k.lencana === 'BERHENTI')
  teks('tabir-judul', k.judul)
  teks('tabir-isi', k.isi)

  const jumlah = ruang ? [...ruang.remoteParticipants.values()].filter((p) => p.identity.startsWith('penonton-')).length + 1 : 0
  $('penonton').hidden = koneksi !== 'siap'
  teks('penonton', `${jumlah} menonton`)

  const segar = ada && telemetri && usiaData !== null && usiaData <= 3000
  document.body.classList.toggle('data-basi', !segar)
  if (!telemetri) return
  const t = telemetri
  teks('mode', namaMode(t.mode))
  teks('fase', segar ? namaFase(t.fase) : 'Tidak diketahui')
  teks('kontrol', segar ? namaKontrol(t) : 'Menunggu data terbaru')
  teks('baterai', segar && t.baterai !== null ? `${Math.round(t.baterai)}%` : '—')
  $('baterai').classList.toggle('rendah', segar && t.baterai !== null && t.baterai <= 25)
  teks('tinggi', segar && t.tinggi !== null ? `${t.tinggi.toFixed(1)} m` : '—')
  teks('fps', segar && t.mode !== 'demo' && t.fps ? `${Math.round(t.fps)} fps` : '—')
  const [geser, maju, naik, putar] = segar ? t.sumbu : [0, 0, 0, 0]
  stik('stik-kiri', putar, naik)
  stik('stik-kanan', geser, maju)

  const tanda = JSON.stringify(riwayat)
  if (riwayat.length && $('riwayat').dataset.tanda !== tanda) {
    $('riwayat').dataset.tanda = tanda
    $('riwayat').replaceChildren(...riwayat.map((r) => {
      const li = document.createElement('li')
      const jam = document.createElement('time')
      jam.textContent = r.jam
      li.append(jam, r.perintah)
      return li
    }))
  }
}

async function masuk(pin, nama) {
  tampilGalat('')
  $('tombol-masuk').disabled = true
  $('tombol-masuk').textContent = 'Menyambungkan…'
  try {
    const izin = await mintaToken(pin, nama)
    simpanan.tulis({ pin, nama })
    $('layar-masuk').hidden = true
    $('layar-siaran').hidden = false
    document.body.dataset.layar = 'siaran'
    gambar()
    await sambung(izin)
    gambar()
  } catch (galat) {
    simpanan.hapus()
    ruang?.disconnect()
    $('layar-siaran').hidden = true
    $('layar-masuk').hidden = false
    document.body.dataset.layar = 'masuk'
    tampilGalat(galat?.name === 'ConnectionError' ? 'Server video tidak terjangkau. Coba lagi sebentar.' : galat.message)
    $('pin').focus()
  } finally {
    $('tombol-masuk').disabled = false
    $('tombol-masuk').textContent = 'Mulai menonton'
  }
}

$('form-masuk').addEventListener('submit', (e) => {
  e.preventDefault()
  const pin = $('pin').value.replace(/\D/g, '')
  if (pin.length !== 6) { tampilGalat('PIN terdiri dari 6 angka.'); $('pin').focus(); return }
  masuk(pin, $('nama').value)
})
$('layar-penuh').addEventListener('click', () => {
  if (document.fullscreenElement) document.exitFullscreen()
  else if ($('panggung').requestFullscreen) $('panggung').requestFullscreen().catch(() => {})
  else video.webkitEnterFullscreen?.() // iPhone hanya mengizinkan layar penuh pada elemen video
})
if (!document.fullscreenEnabled && !video.webkitEnterFullscreen) $('layar-penuh').hidden = true
video.addEventListener('loadeddata', gambar)
video.addEventListener('resize', gambar)
setInterval(gambar, 500)

if (!idSesi) {
  for (const el of $('form-masuk').elements) el.disabled = true
  tampilGalat('Buka halaman ini lewat link atau QR dari pilot.')
} else {
  const lama = simpanan.baca()
  if (lama?.pin) masuk(lama.pin, lama.nama)
  else $('pin').focus()
}
