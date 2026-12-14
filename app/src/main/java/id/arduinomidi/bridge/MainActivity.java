package id.arduinomidi.bridge;

import android.app.*;
import android.os.*;
import android.content.*;
import android.hardware.usb.*;
import android.widget.*;
import android.view.*;
import com.hoho.android.usbserial.driver.*;
import java.util.*;

public class MainActivity extends Activity {

    private static final String ACTION_USB =
        "id.arduinomidi.bridge.USB_PERMISSION";

    private UsbManager usb;
    private Spinner devices, baud;
    private TextView status, monitor;

    private List<UsbSerialDriver> drivers =
        new ArrayList<>();

    private final Handler handler =
        new Handler(Looper.getMainLooper());

    private final BroadcastReceiver receiver =
        new BroadcastReceiver() {

        @Override
        public void onReceive(Context c, Intent i) {

            if (ACTION_USB.equals(i.getAction())) {

                UsbDevice d = i.getParcelableExtra(
                    UsbManager.EXTRA_DEVICE
                );

                if (d != null &&
                    usb.hasPermission(d)) {

                    startBridge(d);

                } else {

                    Toast.makeText(
                        MainActivity.this,
                        "Izin USB ditolak",
                        Toast.LENGTH_SHORT
                    ).show();
                }
            }
        }
    };

    @Override
    public void onCreate(Bundle state) {

        super.onCreate(state);

        usb = (UsbManager)
            getSystemService(USB_SERVICE);

        IntentFilter filter =
            new IntentFilter(ACTION_USB);

        if (Build.VERSION.SDK_INT >= 33) {

            registerReceiver(
                receiver,
                filter,
                Context.RECEIVER_NOT_EXPORTED
            );

        } else {

            registerReceiver(receiver, filter);
        }

        ScrollView scroll = new ScrollView(this);

        LinearLayout layout =
            new LinearLayout(this);

        layout.setOrientation(
            LinearLayout.VERTICAL
        );

        layout.setPadding(30, 50, 30, 30);

        scroll.addView(layout);
        setContentView(scroll);

        TextView title = new TextView(this);

        title.setText("Arduino MIDI Bridge");
        title.setTextSize(28);
        layout.addView(title);

        TextView subtitle = new TextView(this);

        subtitle.setText(
            "Arduino CH340 - Android MIDI - ORG 24"
        );

        layout.addView(subtitle);

        TextView usbLabel = new TextView(this);
        usbLabel.setText("\nUSB Serial Device");
        layout.addView(usbLabel);

        devices = new Spinner(this);
        layout.addView(devices);

        Button refresh = new Button(this);
        refresh.setText("SCAN USB DEVICE");
        refresh.setOnClickListener(v -> scan());
        layout.addView(refresh);

        TextView baudLabel = new TextView(this);
        baudLabel.setText("\nBaud Rate");
        layout.addView(baudLabel);

        baud = new Spinner(this);

        String[] rates = {
            "115200", "57600",
            "38400", "31250", "9600"
        };

        ArrayAdapter<String> adapter =
            new ArrayAdapter<>(
                this,
                android.R.layout.simple_spinner_item,
                rates
            );

        adapter.setDropDownViewResource(
            android.R.layout.simple_spinner_dropdown_item
        );

        baud.setAdapter(adapter);
        layout.addView(baud);

        Button start = new Button(this);

        start.setText("START MIDI BRIDGE");
        start.setOnClickListener(v -> connect());
        layout.addView(start);

        Button stop = new Button(this);

        stop.setText("DISCONNECT");

        stop.setOnClickListener(v ->
            stopService(
                new Intent(this, BridgeService.class)
            )
        );

        layout.addView(stop);

        Button panic = new Button(this);

        panic.setText("STOP SEMUA NADA");

        panic.setOnClickListener(v ->
            VirtualMidi.panic()
        );

        layout.addView(panic);

        status = new TextView(this);
        status.setTextSize(17);
        layout.addView(status);

        monitor = new TextView(this);

        monitor.setTextSize(15);
        monitor.setPadding(20, 20, 20, 20);
        monitor.setBackgroundColor(0xFF172720);
        monitor.setTextColor(0xFF8DE6AD);

        layout.addView(monitor);

        scan();
        handler.post(update);
    }

    private void scan() {

        drivers = UsbSerialProber
            .getDefaultProber()
            .findAllDrivers(usb);

        List<String> names = new ArrayList<>();

        for (UsbSerialDriver d : drivers) {

            names.add(
                d.getClass().getSimpleName()
                + " - "
                + d.getDevice().getDeviceId()
            );
        }

        if (names.isEmpty()) {

            names.add("USB belum terdeteksi");
        }

        ArrayAdapter<String> adapter =
            new ArrayAdapter<>(
                this,
                android.R.layout.simple_spinner_item,
                names
            );

        adapter.setDropDownViewResource(
            android.R.layout.simple_spinner_dropdown_item
        );

        devices.setAdapter(adapter);
    }

    private void connect() {

        if (drivers.isEmpty()) {

            Toast.makeText(
                this,
                "Arduino belum terdeteksi",
                Toast.LENGTH_SHORT
            ).show();

            return;
        }

        UsbDevice d = drivers.get(
            devices.getSelectedItemPosition()
        ).getDevice();

        if (usb.hasPermission(d)) {

            startBridge(d);

        } else {

            Intent permission =
                new Intent(ACTION_USB);

            permission.setPackage(
                getPackageName()
            );

            PendingIntent pi =
                PendingIntent.getBroadcast(
                    this,
                    0,
                    permission,
                    PendingIntent.FLAG_UPDATE_CURRENT |
                    PendingIntent.FLAG_IMMUTABLE
                );

            usb.requestPermission(d, pi);
        }
    }

    private void startBridge(UsbDevice d) {

        Intent i = new Intent(
            this, BridgeService.class
        );

        i.putExtra(
            "deviceId", d.getDeviceId()
        );

        i.putExtra(
            "baud",
            Integer.parseInt(
                baud.getSelectedItem().toString()
            )
        );

        if (Build.VERSION.SDK_INT >= 26) {

            startForegroundService(i);

        } else {

            startService(i);
        }
    }

    private final Runnable update =
        new Runnable() {

        @Override
        public void run() {

            status.setText(
                "\nStatus: " + BridgeService.status
                + "\nMIDI Clients: " + VirtualMidi.clients
            );

            monitor.setText(
                "MIDI MONITOR\n\n"
                + "Bytes: " + BridgeService.bytes
                + "\n"
                + BridgeService.last
            );

            handler.postDelayed(this, 300);
        }
    };

    @Override
    protected void onDestroy() {

        handler.removeCallbacks(update);
        unregisterReceiver(receiver);
        super.onDestroy();
    }
}
