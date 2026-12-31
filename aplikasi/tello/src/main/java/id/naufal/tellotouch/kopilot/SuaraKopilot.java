package id.naufal.tellotouch.kopilot;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import android.util.Log;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.Consumer;

/**
 * Mulut kopilot: text-to-speech Android dengan suara Indonesia yang tersimpan di HP. Suara yang butuh internet tidak pernah
 * dipilih, karena saat terbang HP tersambung ke Wi-Fi drone. Semua panggilan dan kabar balik ada di thread utama.
 */
public final class SuaraKopilot implements AutoCloseable {
    public enum Keadaan { MENYIAPKAN, SIAP, BELUM_ADA_SUARA, GAGAL }
    private final Context context; private final Handler utama = new Handler(Looper.getMainLooper()); private final AudioManager audio; private final AudioFocusRequest fokus; private final AudioAttributes sifat;
    /** Dipanggil saat mulai (true) dan selesai (false) bicara, supaya mikrofon perintah suara bisa dijeda. */
    private final Consumer<Boolean> bicara;
    private final List<String> mesin = new ArrayList<>(); private int mesinKe; private TextToSpeech tts; private Keadaan keadaan = Keadaan.MENYIAPKAN; private String namaMesin = "", namaSuara = "";
    private Kopilot.Ucapan sekarang; private int nomor; private boolean ditutup;
    /** Mikrofon baru dibuka lagi setelah gema kalimat terakhir hilang. */
    private final Runnable gemaHilang;
    private final Runnable macet = () -> { Log.w("KOPILOT", "Suara tidak melapor selesai"); selesai(nomor); };

    private final String bahasa;
    /** @param bahasa kode bahasa suara, "id" untuk Indonesia. */
    public SuaraKopilot(Context c, String bahasa, Consumer<Boolean> bicara) {
        this.bahasa = bahasa;
        context = c.getApplicationContext(); this.bicara = bicara; gemaHilang = () -> bicara.accept(false); audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        // Panduan navigasi: ikut tombol volume media, dan aplikasi musik mengecil sebentar.
        sifat = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
        fokus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(sifat).setOnAudioFocusChangeListener(x -> { }, utama).build();
        siapkan();
    }
    public Keadaan keadaan() { return keadaan; }
    public Kopilot.Ucapan sekarang() { return sekarang; }
    public String rincian() { return keadaan + (namaMesin.isEmpty() ? "" : " · " + namaMesin + " · " + namaSuara); }

    /** Mencari dari awal, misalnya setelah pilot memasang suara Indonesia di pengaturan HP. */
    public void siapkan() {
        if (ditutup) return;
        diam(); if (tts != null) { tts.shutdown(); tts = null; }
        mesin.clear(); mesinKe = 0; namaMesin = namaSuara = ""; keadaan = Keadaan.MENYIAPKAN; buka(null);
    }
    private void buka(String nama) {
        TextToSpeech[] ini = {null};
        try { ini[0] = new TextToSpeech(context, status -> utama.post(() -> dibuka(ini[0], status)), nama); tts = ini[0]; }
        catch (RuntimeException e) { Log.w("KOPILOT", "Mesin suara tidak bisa dibuka", e); keadaan = Keadaan.GAGAL; }
    }
    private void dibuka(TextToSpeech ini, int status) {
        if (ditutup || ini == null || ini != tts) return;
        if (mesinKe == 0) { // mesin bawaan dulu, lalu mesin lain yang terpasang
            LinkedHashSet<String> semua = new LinkedHashSet<>(); try { String bawaan = ini.getDefaultEngine(); for (TextToSpeech.EngineInfo e : ini.getEngines()) if (!e.name.equals(bawaan)) semua.add(e.name); } catch (RuntimeException e) { Log.w("KOPILOT", "Daftar mesin suara tidak terbaca", e); }
            mesin.addAll(semua);
        }
        Voice pilih = status == TextToSpeech.SUCCESS ? suaraOffline(ini) : null;
        if (pilih != null && ini.setVoice(pilih) == TextToSpeech.SUCCESS) {
            ini.setSpeechRate(1.1f); ini.setAudioAttributes(sifat); ini.setOnUtteranceProgressListener(pendengar); keadaan = Keadaan.SIAP; namaSuara = pilih.getName();
            namaMesin = mesinKe == 0 ? String.valueOf(ini.getDefaultEngine()) : mesin.get(mesinKe - 1); Log.i("KOPILOT", "Siap: " + rincian()); return;
        }
        if (mesinKe < mesin.size()) { ini.shutdown(); buka(mesin.get(mesinKe++)); return; }
        keadaan = mesin.isEmpty() && status != TextToSpeech.SUCCESS ? Keadaan.GAGAL : Keadaan.BELUM_ADA_SUARA; Log.i("KOPILOT", rincian());
    }
    private Voice suaraOffline(TextToSpeech t) {
        Voice baik = null;
        try {
            if (t.getVoices() != null) for (Voice v : t.getVoices()) {
                if (v.getLocale() == null || !cocok(v.getLocale()) || v.isNetworkConnectionRequired() || (v.getFeatures() != null && v.getFeatures().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED))) continue;
                if (baik == null || v.getQuality() > baik.getQuality() || (v.getQuality() == baik.getQuality() && v.getName().compareTo(baik.getName()) < 0)) baik = v;
            }
        } catch (RuntimeException e) { Log.w("KOPILOT", "Daftar suara tidak terbaca", e); }
        return baik;
    }
    /** Java lama memakai kode "in" untuk bahasa Indonesia. */
    private boolean cocok(java.util.Locale l) { String b = l.getLanguage(); return b.equals(bahasa) || (bahasa.equals("id") && (b.equals("in") || b.equals("ind"))); }

    /** @return false bila tidak bisa bicara sekarang. */
    public boolean ucapkan(Kopilot.Ucapan u) {
        if (ditutup || keadaan != Keadaan.SIAP) return false;
        String id = String.valueOf(++nomor); utama.removeCallbacks(gemaHilang); bicara.accept(true); sekarang = u;
        if (audio != null) audio.requestAudioFocus(fokus);
        if (tts.speak(u.teks(), TextToSpeech.QUEUE_FLUSH, new Bundle(), id) != TextToSpeech.SUCCESS) { selesai(nomor); return false; }
        utama.removeCallbacks(macet); utama.postDelayed(macet, 5000 + u.teks().length() * 130L); // mikrofon tidak boleh terjeda selamanya
        return true;
    }
    public void diam() { if (tts != null && sekarang != null) tts.stop(); selesai(nomor); }
    private void selesai(int n) {
        if (n != nomor || sekarang == null) return; // kalimat lama yang dipotong
        utama.removeCallbacks(macet); sekarang = null; if (audio != null) audio.abandonAudioFocusRequest(fokus); utama.postDelayed(gemaHilang, 350);
    }
    private final UtteranceProgressListener pendengar = new UtteranceProgressListener() {
        private void lapor(String id) { utama.post(() -> { try { selesai(Integer.parseInt(id)); } catch (NumberFormatException asing) { } }); }
        @Override public void onStart(String id) { }
        @Override public void onDone(String id) { lapor(id); }
        @Override public void onError(String id) { lapor(id); }
        @Override public void onError(String id, int kode) { Log.w("KOPILOT", "Gagal bicara: " + kode); lapor(id); }
        @Override public void onStop(String id, boolean dipotong) { lapor(id); }
    };
    @Override public void close() { diam(); ditutup = true; utama.removeCallbacks(macet); utama.removeCallbacks(gemaHilang); if (tts != null) { tts.shutdown(); tts = null; } }
}
