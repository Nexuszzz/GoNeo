package id.naufal.tellotouch.siaran;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.SystemClock;
import android.text.InputType;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import id.naufal.tellotouch.ui.Theme;
import id.skom.siaran.Siaran;
import org.json.JSONObject;

/**
 * Tampilan siaran online untuk Tello: kartu di menu dan lencana di layar terbang.
 * Kelas ini hanya membaca. Tidak ada jalan dari siaran ke perintah terbang.
 */
public final class PanelSiaran {
    /** @return true bila sedang terbang; dialog dan menu Bagikan ditahan karena kehilangan fokus membuat Tello mendarat. */
    public interface Terbang { boolean ya(); }
    public interface Kabar { void tulis(String pesan); }

    private final Activity layar; private final Siaran siaran; private final Terbang terbang; private final Kabar kabar;
    private final LinearLayout kartu, kode; private final TextView status, pin, tautan, lencana; private final ImageView qr; private final Button mulai, bagikan, atur;
    private String qrTampil = ""; private long lukisPada;

    public PanelSiaran(Activity layar, Siaran siaran, Terbang terbang, Kabar kabar) {
        this.layar = layar; this.siaran = siaran; this.terbang = terbang; this.kabar = kabar;
        kartu = kolom(true); kartu.setPadding(dp(8), dp(6), dp(8), dp(6)); kartu.setBackground(Theme.box(Theme.PANEL, dp(12), Theme.LINE));
        TextView judul = teks("SIARAN ONLINE", 10, Theme.LIME); judul.setTypeface(Theme.MONO); kartu.addView(judul, new LinearLayout.LayoutParams(-1, dp(22)));
        status = teks("", 10, Theme.MUTED); status.setPadding(0, 0, 0, dp(4)); kartu.addView(status, new LinearLayout.LayoutParams(-1, -2));
        kode = kolom(false); kode.setGravity(Gravity.CENTER_VERTICAL); kode.setPadding(0, dp(4), 0, dp(4)); kode.setVisibility(View.GONE); kartu.addView(kode, new LinearLayout.LayoutParams(-1, -2));
        qr = new ImageView(layar); qr.setContentDescription("QR link siaran"); kode.addView(qr, new LinearLayout.LayoutParams(dp(104), dp(104)));
        LinearLayout rincian = kolom(true); rincian.setPadding(dp(10), 0, 0, 0); kode.addView(rincian, new LinearLayout.LayoutParams(0, -2, 1));
        rincian.addView(teks("PIN penonton", 10, Theme.MUTED)); pin = teks("", 22, Theme.TEXT); pin.setTypeface(Theme.MONO); rincian.addView(pin);
        tautan = teks("", 9, Theme.MUTED); rincian.addView(tautan);
        mulai = tombol("Mulai siaran", v -> { if (siaran.aktif()) siaran.berhenti("dihentikan pilot"); else if (siaran.diatur()) siaran.mulai(); else aturServer(); perbarui(); });
        kartu.addView(mulai, baris(44));
        LinearLayout bawah = kolom(false); kartu.addView(bawah, new LinearLayout.LayoutParams(-1, -2));
        bagikan = tombol("Bagikan link & PIN", v -> bagikanLink()); bawah.addView(bagikan, bagian()); atur = tombol("Atur server", v -> aturServer()); bawah.addView(atur, bagian());
        lencana = teks("", 10, Theme.TEXT); lencana.setGravity(Gravity.CENTER); lencana.setPadding(dp(10), 0, dp(10), 0); lencana.setBackground(Theme.box(0xe0b3202c, dp(12), 0)); lencana.setVisibility(View.GONE);
        perbarui();
    }
    public View kartu() { return kartu; }
    public View lencana() { return lencana; }

    /** Boleh dipanggil sesering apa pun; tampilan disegarkan paling cepat tiap 250 ms. */
    public void denyut() { long now = SystemClock.elapsedRealtime(); if (now - lukisPada >= 250) { lukisPada = now; perbarui(); } }

    private void perbarui() {
        JSONObject s = siaran.status(true); String fase = s.optString("fase"); boolean jalan = siaran.aktif(), tayang = fase.equals("TAYANG"), ulang = fase.equals("MENYAMBUNG");
        long detik = s.optLong("detik"); String pesan = s.optString("pesan"), nomor = s.optString("pin");
        isi(status, tayang ? "Sedang siaran · " + s.optInt("penonton") + " menonton" : !pesan.isEmpty() ? pesan : !s.optBoolean("diatur") ? "Atur server dulu, lalu mulai siaran. Server yang sudah diatur di Neo 1 ikut dipakai di sini."
                : "Operator atau teman bisa menonton dari jauh lewat browser. Mereka tidak bisa mengendalikan drone.");
        status.setTextColor(fase.equals("GAGAL") ? Theme.AMBER : tayang ? Theme.GREEN : Theme.MUTED);
        isi(mulai, tayang || ulang ? "Hentikan siaran" : jalan ? "Batalkan" : "Mulai siaran"); mulai.setTextColor(jalan ? Theme.AMBER : Theme.LIME);
        boolean adaKode = jalan && !nomor.isEmpty(); int tampak = adaKode ? View.VISIBLE : View.GONE;
        if (kode.getVisibility() != tampak) kode.setVisibility(tampak); if (bagikan.getVisibility() != tampak) bagikan.setVisibility(tampak);
        if (atur.isEnabled() == jalan) { atur.setEnabled(!jalan); atur.setAlpha(jalan ? .45f : 1); }
        if (adaKode) {
            isi(pin, nomor.length() == 6 ? nomor.substring(0, 3) + " " + nomor.substring(3) : nomor); isi(tautan, s.optString("tautan"));
            String uri = s.optString("qr"); if (!uri.equals(qrTampil)) { qrTampil = uri; qr.setImageBitmap(bacaQr(uri)); }
        }
        isi(lencana, tayang ? String.format(java.util.Locale.US, "● SIARAN %02d:%02d · %d menonton", detik / 60, detik % 60, s.optInt("penonton")) : ulang ? "SIARAN TERPUTUS · MENYAMBUNG" : jalan ? "MENYIAPKAN SIARAN…" : "");
        int lencanaTampak = jalan ? View.VISIBLE : View.GONE; if (lencana.getVisibility() != lencanaTampak) lencana.setVisibility(lencanaTampak);
    }
    private static Bitmap bacaQr(String uri) {
        int koma = uri.indexOf(','); if (koma < 0) return null;
        try { byte[] b = Base64.decode(uri.substring(koma + 1), Base64.DEFAULT); return BitmapFactory.decodeByteArray(b, 0, b.length); } catch (IllegalArgumentException rusak) { return null; }
    }
    private boolean tahan() { if (!terbang.ya()) return false; kabar.tulis("Landing dahulu: membuka jendela lain membuat drone mendarat."); return true; }
    private void aturServer() {
        if (tahan()) return;
        EditText alamat = new EditText(layar), kunci = new EditText(layar);
        alamat.setHint("https://siaran.contoh.com"); alamat.setText(siaran.alamat()); alamat.setSingleLine(true); alamat.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        kunci.setHint(siaran.diatur() ? "Kosongkan bila tidak diganti" : "Minimal 12 karakter"); kunci.setSingleLine(true); kunci.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        LinearLayout isian = kolom(true); isian.setPadding(dp(20), dp(10), dp(20), 0);
        for (Object[] satu : new Object[][]{{"Alamat halaman siaran", alamat}, {"Kunci pilot", kunci}}) { TextView nama = new TextView(layar); nama.setText((String) satu[0]); isian.addView(nama); isian.addView((View) satu[1]); }
        ScrollView gulir = new ScrollView(layar); gulir.addView(isian);
        AlertDialog dialog = new AlertDialog.Builder(layar).setTitle("Server siaran").setView(gulir).setPositiveButton("Simpan", null).setNegativeButton("Batal", null).show();
        // Dialog tetap terbuka bila isian salah, jadi yang sudah diketik tidak hilang.
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String galat = siaran.atur(alamat.getText().toString(), kunci.getText().toString());
            if (galat != null) { (galat.startsWith("Kunci") ? kunci : alamat).setError(galat); return; }
            dialog.dismiss(); kabar.tulis("Server siaran tersimpan"); perbarui();
        });
    }
    private void bagikanLink() {
        String isi = siaran.teksBagikan(); if (isi == null || tahan()) return;
        layar.startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, isi), "Bagikan link siaran"));
    }

    private int dp(float n) { return Math.round(n * layar.getResources().getDisplayMetrics().density); }
    private static void isi(TextView v, String teks) { if (!teks.contentEquals(v.getText())) v.setText(teks); }
    private LinearLayout kolom(boolean tegak) { LinearLayout l = new LinearLayout(layar); l.setOrientation(tegak ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL); return l; }
    private TextView teks(String isi, int ukuran, int warna) { TextView v = new TextView(layar); v.setText(isi); v.setTextSize(ukuran); v.setTextColor(warna); return v; }
    private Button tombol(String isi, View.OnClickListener klik) {
        Button b = new Button(layar); b.setText(isi); b.setTextSize(11); b.setAllCaps(false); b.setTextColor(Theme.TEXT); b.setPadding(dp(8), 0, dp(8), 0); b.setMinHeight(0); b.setMinimumHeight(0); b.setMinWidth(0); b.setMinimumWidth(0);
        b.setBackground(Theme.box(Theme.KEY, dp(12), Theme.LINE)); b.setElevation(0); b.setStateListAnimator(null); b.setOnClickListener(klik); return b;
    }
    private LinearLayout.LayoutParams baris(int tinggi) { LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, dp(tinggi)); p.setMargins(0, dp(3), 0, dp(3)); return p; }
    private LinearLayout.LayoutParams bagian() { LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(40), 1); p.setMargins(dp(2), dp(2), dp(2), dp(2)); return p; }
}
