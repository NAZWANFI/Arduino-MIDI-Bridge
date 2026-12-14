package id.arduinomidi.bridge;

import android.media.midi.*;
import java.io.IOException;

public class VirtualMidi extends MidiDeviceService {

    static volatile MidiReceiver output;
    static volatile int clients;

    @Override
    public MidiReceiver[] onGetInputPortReceivers() {
        return new MidiReceiver[0];
    }

    @Override
    public void onDeviceStatusChanged(MidiDeviceStatus status) {
        clients = status.getOutputPortOpenCount(0);
        output = clients > 0
                ? getOutputPortReceivers()[0] : null;
    }

    @Override
    public void onDestroy() {
        output = null;
        clients = 0;
        super.onDestroy();
    }

    static void send(byte[] data, int n) throws IOException {
        MidiReceiver r = output;

        if (r != null)
            r.send(data, 0, n, System.nanoTime());
    }

    static void panic() {
        for (int c = 0; c < 16; c++) {
            try {
                send(new byte[]{
                    (byte)(0xB0 | c), 64, 0,
                    (byte)(0xB0 | c), 123, 0,
                    (byte)(0xB0 | c), 120, 0
                }, 9);
            } catch (IOException ignored) {}
        }
    }
}