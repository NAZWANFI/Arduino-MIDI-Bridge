package id.arduinomidi.bridge;

import android.app.*;
import android.content.*;
import android.hardware.usb.*;
import android.os.*;
import com.hoho.android.usbserial.driver.*;
import java.io.IOException;

public class BridgeService extends Service {

    static volatile String status =
        "Belum terhubung";

    static volatile String last = "—";
    static volatile long bytes;
    static volatile boolean active;

    private volatile boolean run;
    private Thread worker;

    private static final char[] HEX =
        "0123456789ABCDEF".toCharArray();

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }

    @Override
    public int onStartCommand(
            Intent i, int flags, int id) {

        if (worker != null)
            return START_NOT_STICKY;

        if (i == null) {

            stopSelf();
            return START_NOT_STICKY;
        }

        UsbManager mgr =
            (UsbManager)getSystemService(USB_SERVICE);

        int deviceId =
            i.getIntExtra("deviceId", -1);

        int baud =
            i.getIntExtra("baud", 115200);

        UsbSerialDriver selected = null;

        for (UsbSerialDriver d :
            UsbSerialProber.getDefaultProber()
                .findAllDrivers(mgr)) {

            if (d.getDevice().getDeviceId()
                    == deviceId) {

                selected = d;
                break;
            }
        }

        if (selected == null ||
            !mgr.hasPermission(selected.getDevice())) {

            status = "USB tidak tersedia / izin ditolak";

            stopSelf();
            return START_NOT_STICKY;
        }

        NotificationManager nm =
            getSystemService(NotificationManager.class);

        if (Build.VERSION.SDK_INT >= 26) {

            nm.createNotificationChannel(
                new NotificationChannel(
                    "bridge",
                    "MIDI Bridge",
                    NotificationManager.IMPORTANCE_LOW
                )
            );
        }

        PendingIntent pi =
            PendingIntent.getActivity(
                this,
                0,
                new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE
            );

        Notification.Builder nb =
            Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, "bridge")
                : new Notification.Builder(this);

        startForeground(1, nb
            .setSmallIcon(
                android.R.drawable.ic_media_play
            )
            .setContentTitle(
                "Arduino MIDI Bridge v1.1"
            )
            .setContentText(
                "Low Latency MIDI aktif"
            )
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
        );

        final UsbSerialDriver driver = selected;

        run = true;
        active = true;
        bytes = 0;
        last = "—";

        status = "Membuka USB...";

        worker = new Thread(
            () -> readLoop(mgr, driver, baud),
            "usb-midi"
        );

        worker.start();

        return START_NOT_STICKY;
    }

    private void readLoop(
            UsbManager mgr,
            UsbSerialDriver driver,
            int baud) {

        UsbDeviceConnection conn = null;
        UsbSerialPort port = null;

        try {

            conn = mgr.openDevice(
                driver.getDevice()
            );

            if (conn == null)
                throw new Exception(
                    "USB gagal dibuka"
                );

            port = driver.getPorts().get(0);

            port.open(conn);

            port.setParameters(
                baud,
                8,
                UsbSerialPort.STOPBITS_1,
                UsbSerialPort.PARITY_NONE
            );

            status =
                "USB terhubung - " + baud + " baud";

            byte[] buffer = new byte[4096];

            MidiParser parser = new MidiParser();

            long lastMonitor = 0;

            while (run) {

                int n = port.read(buffer, 100);

                if (n <= 0)
                    continue;

                bytes += n;

                // MIDI dikirim terlebih dahulu.
                for (int j = 0; j < n; j++) {

                    parser.accept(buffer[j] & 0xFF);
                }

                // Monitor diperbarui secara terbatas
                // agar tidak membebani jalur MIDI.
                long now =
                    SystemClock.elapsedRealtime();

                if (now - lastMonitor >= 100) {

                    last = toHex(
                        buffer,
                        Math.min(n, 24)
                    );

                    lastMonitor = now;
                }
            }

        } catch (Exception e) {

            if (run) {

                status =
                    "Koneksi gagal: " + e.getMessage();
            }

        } finally {

            VirtualMidi.panicOnDisconnect();

            if (port != null) {

                try {

                    port.close();

                } catch (Exception ignored) {}
            }

            if (conn != null)
                conn.close();

            active = false;
            run = false;

            stopSelf();
        }
    }

    // Menyusun pesan MIDI yang mungkin
    // terpotong di antara pembacaan USB.

    private static class MidiParser {

        private final byte[] message =
            new byte[3];

        private final byte[] realtime =
            new byte[1];

        private int runningStatus = 0;
        private int count = 0;
        private int expected = 0;

        void accept(int b)
                throws IOException {

            // MIDI System Real-Time
            if (b >= 0xF8) {

                realtime[0] = (byte)b;

                VirtualMidi.send(realtime, 1);
                return;
            }

            // Status byte MIDI
            if ((b & 0x80) != 0) {

                count = 0;

                // Parser difokuskan pada pesan
                // channel MIDI keyboard.
                if (b >= 0xF0) {

                    runningStatus = 0;
                    expected = 0;
                    return;
                }

                runningStatus = b;

                int type = b & 0xF0;

                expected =
                    (type == 0xC0 ||
                     type == 0xD0) ? 2 : 3;

                message[0] = (byte)b;
                count = 1;

                return;
            }

            if (runningStatus == 0)
                return;

            // Mendukung MIDI Running Status
            if (count == 0) {

                message[0] =
                    (byte)runningStatus;

                count = 1;
            }

            message[count++] = (byte)b;

            if (count == expected) {

                // Langsung kirim pesan lengkap.
                VirtualMidi.send(message, expected);

                count = 0;
            }
        }
    }

    private static String toHex(
            byte[] data, int n) {

        StringBuilder s =
            new StringBuilder(n * 3);

        for (int j = 0; j < n; j++) {

            int v = data[j] & 0xFF;

            s.append(HEX[v >>> 4]);
            s.append(HEX[v & 15]);
            s.append(' ');
        }

        return s.toString();
    }

    @Override
    public void onDestroy() {

        run = false;

        active = false;

        if (status.startsWith("USB terhubung") ||
            status.startsWith("Membuka")) {

            status = "Terputus";
        }

        stopForeground(true);

        super.onDestroy();
    }
}