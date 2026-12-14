package id.arduinomidi.bridge;

import android.app.*;
import android.content.*;
import android.hardware.usb.*;
import android.os.*;
import com.hoho.android.usbserial.driver.*;
import java.util.Locale;

public class BridgeService extends Service {

    static volatile String status = "Belum terhubung", last = "—";
    static volatile long bytes;
    static volatile boolean active;

    private volatile boolean run;
    private Thread worker;

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }

    @Override
    public int onStartCommand(Intent i, int flags, int id) {

        if (worker != null) return START_NOT_STICKY;

        if (i == null) {
            stopSelf();
            return START_NOT_STICKY;
        }

        UsbManager mgr = (UsbManager) getSystemService(USB_SERVICE);

        int deviceId = i.getIntExtra("deviceId", -1);
        int baud = i.getIntExtra("baud", 115200);

        UsbSerialDriver selected = null;

        for (UsbSerialDriver d : UsbSerialProber
                .getDefaultProber().findAllDrivers(mgr)) {

            if (d.getDevice().getDeviceId() == deviceId) {
                selected = d;
                break;
            }
        }

        if (selected == null ||
                !mgr.hasPermission(selected.getDevice())) {

            status = "USB tidak tersedia / izin belum diberikan";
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

        PendingIntent pi = PendingIntent.getActivity(
            this, 0,
            new Intent(this, MainActivity.class),
            PendingIntent.FLAG_IMMUTABLE
        );

        Notification.Builder nb =
            Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, "bridge")
                : new Notification.Builder(this);

        startForeground(1, nb
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("Arduino MIDI Bridge")
            .setContentText("USB MIDI aktif - buka ORG 24")
            .setContentIntent(pi)
            .setOngoing(true)
            .build());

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
            UsbSerialDriver d,
            int baud) {

        UsbDeviceConnection conn = null;
        UsbSerialPort port = null;

        try {

            conn = mgr.openDevice(d.getDevice());

            if (conn == null)
                throw new Exception("USB gagal dibuka");

            port = d.getPorts().get(0);
            port.open(conn);

            port.setParameters(
                baud,
                8,
                UsbSerialPort.STOPBITS_1,
                UsbSerialPort.PARITY_NONE
            );

            status = "USB terhubung - " + baud + " baud";

            byte[] buf = new byte[1024];

            while (run) {

                int n = port.read(buf, 100);

                if (n > 0) {

                    bytes += n;

                    StringBuilder s = new StringBuilder();

                    for (int j = 0; j < Math.min(n, 24); j++) {
                        s.append(String.format(
                            Locale.US, "%02X ", buf[j] & 255
                        ));
                    }

                    last = s.toString();

                    try {
                        VirtualMidi.send(buf, n);
                    } catch (java.io.IOException e) {
                        status = "USB aktif; MIDI output gagal: "
                                + e.getMessage();
                    }
                }
            }

        } catch (Exception e) {

            if (run)
                status = "Koneksi gagal: " + e.getMessage();

        } finally {

            VirtualMidi.panic();

            if (port != null) {
                try {
                    port.close();
                } catch (Exception ignored) {}
            }

            if (conn != null) conn.close();

            active = false;
            run = false;

            stopSelf();
        }
    }

    @Override
    public void onDestroy() {

        run = false;

        if (worker != null &&
                worker != Thread.currentThread()) {

            try {
                worker.join(500);
            } catch (InterruptedException ignored) {}
        }

        active = false;

        if (status.startsWith("USB terhubung") ||
                status.startsWith("Membuka")) {
            status = "Terputus";
        }

        stopForeground(true);
        super.onDestroy();
    }
}
