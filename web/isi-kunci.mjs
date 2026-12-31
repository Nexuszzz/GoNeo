/**
 * Mengisi kunci server siaran ke Vercel, lalu memasang web-nya.
 *
 * Dijalankan sendiri oleh pemilik akun: node isi-kunci.mjs
 * Hanya kunci Gemini (tanya jawab kopilot):  node isi-kunci.mjs gemini
 * Yang rahasia tidak ditampilkan di layar dan tidak disimpan ke file mana pun di laptop.
 */
import { spawnSync } from 'node:child_process'
import { createInterface } from 'node:readline/promises'
import { stdin, stdout } from 'node:process'
import { MODEL_BAWAAN, konfigurasiGemini, tanyaGemini } from './lib/gemini.js'
import { izinLive, konfigurasiLive } from './lib/live.js'
import { konfigurasi, tokenLiveKit } from './lib/siaran.js'

const bersih = (teks) => teks.trim().replace(/^[A-Z_]+=/, '').replace(/^["']|["']$/g, '').trim()

async function tanya(pertanyaan) {
  const rl = createInterface({ input: stdin, output: stdout })
  const jawab = await rl.question(pertanyaan)
  rl.close()
  return bersih(jawab)
}

function tanyaRahasia(pertanyaan) {
  stdout.write(pertanyaan)
  return new Promise((selesai, batal) => {
    let isi = ''
    stdin.setRawMode(true)
    stdin.resume()
    stdin.setEncoding('utf8')
    const tutup = () => {
      stdin.off('data', terima)
      stdin.setRawMode(false)
      stdin.pause()
      stdout.write('\n')
    }
    const terima = (potongan) => {
      // Sebagian terminal membungkus teks tempelan dengan penanda ini.
      for (const huruf of potongan.replace(/\x1b\[20[01]~/g, '')) {
        if (huruf === '\u0003') { tutup(); return batal(new Error('Dibatalkan.')) }
        if (huruf === '\r' || huruf === '\n') { tutup(); return selesai(bersih(isi)) }
        if (huruf === '\u007f' || huruf === '\b') { if (isi) { isi = isi.slice(0, -1); stdout.write('\b \b') } continue }
        if (huruf >= ' ') { isi += huruf; stdout.write('*') }
      }
    }
    stdin.on('data', terima)
  })
}

function vercel(argumen, masukan) {
  // Nilai rahasia lewat stdin, bukan argumen, supaya tidak terlihat di daftar proses.
  const hasil = spawnSync(`vercel ${argumen}`, { shell: true, input: masukan, encoding: 'utf8', cwd: import.meta.dirname })
  if (hasil.status !== 0) throw new Error(`Perintah "vercel ${argumen.split(' ').slice(0, 3).join(' ')}" gagal:\n${hasil.stderr.trim()}`)
  return hasil.stdout.trim()
}

async function periksaLiveKit(cfg) {
  const sekarang = Math.floor(Date.now() / 1000)
  const token = tokenLiveKit(cfg, { identitas: 'periksa', nama: 'periksa', izin: { roomJoin: undefined, roomList: true }, sekarang, sampai: sekarang + 60 })
  let jawaban
  try {
    jawaban = await fetch(`${cfg.url.replace(/^ws/, 'http').replace(/\/+$/, '')}/twirp/livekit.RoomService/ListRooms`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
      body: '{}',
      signal: AbortSignal.timeout(15_000),
    })
  } catch {
    throw new Error('LIVEKIT_URL tidak bisa dihubungi. Periksa lagi alamatnya.')
  }
  if (jawaban.status === 401 || jawaban.status === 403) throw new Error('API Key atau API Secret tidak cocok dengan proyek LiveKit itu.')
  if (!jawaban.ok) throw new Error(`LiveKit menjawab kode ${jawaban.status}. Coba lagi sebentar.`)
}

async function ujiOnline(alamat, kunciPilot) {
  const kirim = async (jalur, header, isi) => {
    const r = await fetch(`${alamat}${jalur}`, { method: 'POST', headers: header, body: isi, signal: AbortSignal.timeout(20_000) })
    return { status: r.status, isi: await r.json().catch(() => ({})) }
  }
  const mulai = await kirim('/api/mulai', { Authorization: `Bearer ${kunciPilot}` })
  if (mulai.status !== 200) throw new Error(`Web sudah terpasang, tapi membuka sesi gagal (${mulai.status}): ${mulai.isi.error ?? 'tanpa pesan'}`)
  const masuk = await kirim('/api/masuk', { 'Content-Type': 'application/json' }, JSON.stringify({ id: mulai.isi.id, pin: mulai.isi.pin }))
  if (masuk.status !== 200) throw new Error(`Web sudah terpasang, tapi PIN penonton gagal (${masuk.status}).`)
}

/** Sama persis dengan yang dilakukan HP: minta izin, sambung, menyuruh, lalu menunggu AI memilih fungsi. Tidak ada drone yang bergerak. */
async function ujiLive(env) {
  const izin = await izinLive(konfigurasiLive(env))
  return new Promise((selesai, batal) => {
    const s = new WebSocket(`${izin.alamat}?access_token=${encodeURIComponent(izin.token)}`)
    let dipanggil = '', suara = 0, kata = ''
    const tutup = (fungsi, isi) => { clearTimeout(waktu); s.close(1000); fungsi(isi) }
    const waktu = setTimeout(() => tutup(batal, new Error('Gemini Live tidak menjawab dalam 25 detik.')), 25_000)
    s.onopen = () => s.send(JSON.stringify({ setup: izin.setup }))
    s.onclose = (e) => { clearTimeout(waktu); batal(new Error(`sambungan ditutup (${e.code}) ${String(e.reason).slice(0, 160)}`)) }
    s.onmessage = async (e) => {
      const p = JSON.parse(typeof e.data === 'string' ? e.data : await e.data.text())
      if (p.setupComplete) s.send(JSON.stringify({ realtimeInput: { text: 'Maju satu meter.' } }))
      for (const f of p.toolCall?.functionCalls ?? []) {
        dipanggil += `${f.name}(${JSON.stringify(f.args)}) `
        s.send(JSON.stringify({ toolResponse: { functionResponses: [{ id: f.id, name: f.name, response: { hasil: 'selesai, bergeser 1 meter' }, scheduling: 'WHEN_IDLE' }] } }))
      }
      for (const b of p.serverContent?.modelTurn?.parts ?? []) suara += b.inlineData ? Buffer.from(b.inlineData.data, 'base64').length : 0
      kata += p.serverContent?.outputTranscription?.text ?? ''
      if (p.serverContent?.turnComplete && dipanggil && suara) tutup(selesai, `bisa. AI memanggil ${dipanggil.trim()}, lalu bicara ${(suara / 48000).toFixed(1)} detik: "${kata.trim()}"`)
      else if (p.serverContent?.turnComplete && suara && !dipanggil) tutup(selesai, `tersambung dan bicara, tapi tidak memanggil fungsi: "${kata.trim()}"`)
    }
  })
}

async function isiGemini() {
  console.log('\nPengaturan Gemini untuk tanya jawab kopilot Tello')
  console.log('Buat kuncinya di aistudio.google.com > Get API key. Batasi kunci itu khusus untuk Gemini API.\n')
  const kunci = await tanyaRahasia('GEMINI_API_KEY : ')
  if (!/^[\w.-]{20,}$/.test(kunci)) throw new Error('Kunci Gemini tidak lengkap.')
  process.stdout.write(`Bertanya ke ${MODEL_BAWAAN}... `)
  const { jawaban } = await tanyaGemini(konfigurasiGemini({ GEMINI_API_KEY: kunci }), { pertanyaan: 'Ini uji sambungan. Sapa pilot dengan satu kalimat pendek.', data: { keadaan: 'di darat', baterai: 80 } })
  console.log(`dijawab: "${jawaban}"`)
  process.stdout.write('Mencoba Gemini Live (menyuruh "maju satu meter")... ')
  try { console.log(await ujiLive({ GEMINI_API_KEY: kunci })) } catch (galat) { console.log(`BELUM BISA: ${galat.message}\nTanya jawab biasa tetap bisa dipakai.`) }
  process.stdout.write('Menyimpan GEMINI_API_KEY ke Vercel... ')
  vercel('env add GEMINI_API_KEY production --sensitive --force --yes', kunci)
  process.stdout.write('ok.\nMemasang web (sekitar 1 menit)... ')
  vercel('deploy --prod --yes')
  console.log('ok.\n\nSelesai. Di HP: buka Tello, tekan Tanya.\n')
}

try {
  if (!stdin.isTTY) throw new Error('Jalankan skrip ini langsung di terminal.')
  if (process.argv[2] === 'gemini') {
    await isiGemini()
    process.exit(0)
  }
  console.log('\nPengaturan server siaran SKOM')
  console.log('Tiga isian pertama ada di LiveKit Cloud > Settings > API keys.\n')
  const url = await tanya('1. LIVEKIT_URL (wss://...)      : ')
  const kunci = await tanya('2. LIVEKIT_API_KEY              : ')
  const rahasia = await tanyaRahasia('3. LIVEKIT_API_SECRET           : ')
  console.log('\nKunci pilot: karang sendiri, minimal 12 karakter tanpa spasi. Nanti diketik di HP pilot.')
  const pilot = await tanyaRahasia('4. Kunci pilot                  : ')
  if (pilot !== await tanyaRahasia('   Ulangi kunci pilot           : ')) throw new Error('Kunci pilot yang diulang tidak sama.')
  if (!/^[!-~]+$/.test(pilot)) throw new Error('Kunci pilot hanya boleh huruf, angka, dan simbol tanpa spasi.')

  const nilai = { LIVEKIT_URL: url, LIVEKIT_API_KEY: kunci, LIVEKIT_API_SECRET: rahasia, SIARAN_KUNCI_PILOT: pilot }
  const cfg = konfigurasi(nilai)
  if (!cfg.url.startsWith('wss://')) throw new Error('LIVEKIT_URL harus diawali wss://')

  process.stdout.write('\nMemeriksa kunci ke LiveKit... ')
  await periksaLiveKit(cfg)
  console.log('cocok.')
  for (const [nama, isi] of Object.entries(nilai)) {
    process.stdout.write(`Menyimpan ${nama} ke Vercel... `)
    vercel(`env add ${nama} production --sensitive --force --yes`, isi)
    console.log('ok.')
  }
  process.stdout.write('Memasang web (sekitar 1 menit)... ')
  vercel('deploy --prod --yes')
  console.log('ok.')
  const alamat = process.argv[2] ?? 'https://skom-siaran.vercel.app'
  process.stdout.write('Menguji web yang sudah online... ')
  await ujiOnline(alamat, pilot)
  console.log('berhasil.')
  console.log(`\nSelesai. Isi di HP pilot (Menu > Siaran online > Atur server):`)
  console.log(`  Alamat halaman siaran : ${alamat}`)
  console.log('  Kunci pilot           : yang tadi kamu karang\n')
} catch (galat) {
  console.error(`\n\nBerhenti: ${galat.message}\nJalankan lagi skrip ini kalau sudah diperbaiki.\n`)
  process.exitCode = 1
}
