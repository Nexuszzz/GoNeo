package id.zekken.moontopia;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.PixelCopy;
import id.zekken.moontopia.core.Duml;
import id.zekken.moontopia.core.HevcStream;
import id.zekken.moontopia.core.PictureHealth;
import java.io.*;
import java.lang.reflect.Field;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Mengulang kejadian 29 Des 2026 dengan decoder Android asli: RC-N3 tidak mengirim konfigurasi maupun keyframe,
 * dan cache di HP masih 1080x1920 padahal alirannya 1920x1080. RC-N3 ditiru lewat pasangan soket; tanpa radio dan drone.
 */
public final class O4RecoveryInstrumentation extends Instrumentation {
    private static final String STALE = "0000000140010c01ffff016000000300900000030000030078ba024000000001420101016000000300900000030000030078a0021c801e0596eae4c2f0168080000003008000000f04000000014401c173c089";
    private final StringBuilder trace = new StringBuilder();
    /** Nomor gambar yang sengaja dibuang untuk meniru paket hilang; -1 = tidak ada. */
    private int drop = -1;
    /** Jeda antar gambar (ms). Emulator jauh lebih lambat dari HP, jadi bisa diperlambat. */
    private int interval = 33;

    @Override public void onCreate(Bundle arguments) { super.onCreate(arguments); if (arguments != null) {
            drop = Integer.parseInt(arguments.getString("drop", "-1"));
            interval = Integer.parseInt(arguments.getString("interval", "33"));
        }
        start();
    }

    @Override public void onStart() {
        Bundle out = new Bundle();
        try {
            run();
            out.putString("stream", "PASS\n" + trace);
            finish(Activity.RESULT_OK, out);
        } catch (Throwable e) {
            StringWriter w = new StringWriter();
            e.printStackTrace(new PrintWriter(w));
            out.putString("stream", "FAIL " + w + "\n" + trace);
            finish(Activity.RESULT_CANCELED, out);
        }
    }

    private void run() throws Exception {
        getTargetContext().getSharedPreferences("moontopia_neo", 0).edit().clear().commit();
        getTargetContext().getSharedPreferences("moontopia_o4", 0).edit().clear().putString("hevc_csd", STALE).commit();
        MainActivity activity = (MainActivity) startActivitySync(new Intent(getTargetContext(), MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        Field field = MainActivity.class.getDeclaredField("service");
        field.setAccessible(true);
        long end = SystemClock.uptimeMillis() + 60_000;
        while ((field.get(activity) == null || ((ControlService) field.get(activity)).sharedSurface == null) && SystemClock.uptimeMillis() < end) Thread.sleep(200);
        ControlService service = (ControlService) field.get(activity);
        if (service == null || service.sharedSurface == null) throw new AssertionError("service/surface not ready");
        runOnMainSync(() -> service.setMode("o4"));

        List<byte[]> units = new ArrayList<>();
        ByteArrayOutputStream unit = new ByteArrayOutputStream();
        try (InputStream in = getContext().getAssets().open("o4-tanpa-keyframe.hevc")) {
            for (byte[] nal : HevcStream.nals(in.readAllBytes())) {
                if (HevcStream.nalType(nal) == 35 && unit.size() > 0) { units.add(unit.toByteArray()); unit.reset(); }
                unit.write(nal);
            }
        }
        ParcelFileDescriptor[] pair = ParcelFileDescriptor.createSocketPair();
        service.rcn3.startReader(pair[0], "RC-N3 tiruan");
        boolean[] sending = {true};
        Thread sender = new Thread(() -> {
            try (FileOutputStream link = new FileOutputStream(pair[1].getFileDescriptor())) {
                int number = 0;
                for (byte[] au : units) {
                    if (number++ >= drop && drop >= 0 && number <= drop + 4) { trace.append("gambar ").append(drop).append(" dibuang\n"); continue; }
                    for (int at = 0; at < au.length; at += 4080) {
                        byte[] part = Arrays.copyOfRange(au, at, Math.min(au.length, at + 4080)), head = new byte[8];
                        head[0] = 0x55; head[1] = (byte) 0xcc;
                        Duml.put16(head, 2, 0x574a);
                        Duml.put32(head, 4, part.length);
                        link.write(Duml.concat(head, part));
                    }
                    Thread.sleep(interval);
                }
            } catch (Exception closed) { trace.append("link: ").append(closed).append('\n'); }
            sending[0] = false;
        }, "rcn3-tiruan");
        sender.start();

        long began = SystemClock.uptimeMillis();
        double worst = 0, last = 1;
        String before = "";
        boolean recovered = false;
        while (sending[0]) {
            Thread.sleep(500);
            if (service.decoder.renderedCurrent == 0) continue;
            Bitmap image = copy(service, 320, 180);
            if (image == null) continue;
            int[] pixels = new int[320 * 180];
            image.getPixels(pixels, 0, 320, 0, 0, 320, 180);
            last = PictureHealth.blank(pixels, 320);
            String size = service.decoder.width + "x" + service.decoder.height;
            String trial = service.rcn3.report().replaceAll("(?s).*(cfgTrial=\\S+).*", "$1");
            Field updates = MainActivity.class.getDeclaredField("textureUpdatesCurrent");
            updates.setAccessible(true);
            trace.append(String.format(Locale.ROOT, "%5d ms %s kosong=%.2f %s in=%d out=%d layar=%d %s%n", SystemClock.uptimeMillis() - began, size, last, trial,
                    service.decoder.inputsCurrent, service.decoder.renderedCurrent, updates.getLong(activity), service.decoder.summary().replaceAll("(?s).*(queuePeak=.*)", "$1")));
            if (size.equals("1080x1920") && last > worst) { worst = last; before = size; save(image, "rusak.png"); }
            if (trial.endsWith("/ok") && size.equals("1920x1080")) { recovered = true; save(image, "pulih.png"); }
        }
        trace.append("permintaan keyframe terkirim: ").append(service.rcn3.idrRequestsSent()).append('\n');
        if (!trace.toString().contains("cfgTrial=1080x1920:")) throw new AssertionError("the stale size was never rejected, worst=" + worst);
        // Pola uji sendiri memuat sekitar 0,14 abu-abu rata. Pada kecepatan penuh emulator selalu tertinggal, jadi hanya pemulihannya yang dinilai.
        if (!recovered || (interval >= 60 && last > .2)) throw new AssertionError("picture did not recover, blank=" + last);
        if (service.rcn3.idrRequestsSent() == 0) throw new AssertionError("no keyframe was requested");
        long quiet = id.zekken.moontopia.core.NeoClient.now() - service.decoder.lastFrame;
        if (quiet > 4000) throw new AssertionError("picture froze " + quiet + " ms before the end");
        pair[1].close();
    }

    private Bitmap copy(ControlService service, int width, int height) throws Exception {
        HandlerThread thread = new HandlerThread("copy");
        thread.start();
        Bitmap image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        CountDownLatch done = new CountDownLatch(1);
        int[] result = {-1};
        try {
            PixelCopy.request(service.sharedSurface, image, code -> { result[0] = code; done.countDown(); }, new Handler(thread.getLooper()));
            done.await(3, TimeUnit.SECONDS);
        } catch (IllegalArgumentException surfaceBusy) {
            return null;
        } finally { thread.quitSafely(); }
        return result[0] == PixelCopy.SUCCESS ? image : null;
    }

    private void save(Bitmap image, String name) throws IOException {
        try (FileOutputStream file = new FileOutputStream(new File(getTargetContext().getFilesDir(), name))) {
            image.compress(Bitmap.CompressFormat.PNG, 100, file);
        }
    }
}
