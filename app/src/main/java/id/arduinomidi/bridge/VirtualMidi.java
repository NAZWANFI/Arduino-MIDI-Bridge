package id.arduinomidi.bridge;

import android.media.midi.*;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;

public class VirtualMidi extends MidiDeviceService {

    static volatile MidiReceiver output;
    static volatile int clients;

    private static final Object lock = new Object();

    private static final boolean[][] activeNotes =
        new boolean[16][128];

    private static final boolean[] usedChannels =
        new boolean[16];

    private static final AtomicBoolean resetting =
        new AtomicBoolean(false);

    @Override
    public MidiReceiver[] onGetInputPortReceivers() {
        return new MidiReceiver[0];
    }

    @Override
    public void onDeviceStatusChanged(
            MidiDeviceStatus status) {

        synchronized (lock) {

            clients = status.getOutputPortOpenCount(0);

            output = clients > 0
                ? getOutputPortReceivers()[0]
                : null;
        }
    }

    static void send(byte[] data, int n)
            throws IOException {

        synchronized (lock) {

            MidiReceiver r = output;

            if (r == null || n <= 0)
                return;

            r.send(data, 0, n, 0);

            int status = data[0] & 0xFF;

            if (status >= 0x80 && status < 0xF0) {

                int channel = status & 0x0F;
                int type = status & 0xF0;

                usedChannels[channel] = true;

                if (n == 3) {

                    int note = data[1] & 0x7F;
                    int velocity = data[2] & 0x7F;

                    if (type == 0x90) {

                        activeNotes[channel][note] =
                            velocity > 0;

                    } else if (type == 0x80) {

                        activeNotes[channel][note] = false;
                    }
                }
            }
        }
    }

    static void panic() {
        resetNotes(true);
    }

    static void panicOnDisconnect() {
        resetNotes(false);
    }

    private static void resetNotes(boolean fullReset) {

        if (!resetting.compareAndSet(false, true))
            return;

        new Thread(() -> {

            try {

                synchronized (lock) {

                    MidiReceiver r = output;

                    for (int c = 0; c < 16; c++) {

                        if (!usedChannels[c] && c != 0)
                            continue;

                        sendControl(r, c, 64, 0);

                        for (int note = 0;
                             note < 128; note++) {

                            if (fullReset ||
                                activeNotes[c][note]) {

                                sendRaw(r,
                                    (byte)(0x80 | c),
                                    (byte)note,
                                    (byte)0
                                );
                            }

                            activeNotes[c][note] = false;
                        }

                        sendControl(r, c, 123, 0);
                        sendControl(r, c, 120, 0);
                    }
                }

            } finally {

                resetting.set(false);
            }

        }, "midi-reset").start();
    }

    private static void sendControl(
            MidiReceiver r,
            int channel,
            int control,
            int value) {

        sendRaw(r,
            (byte)(0xB0 | channel),
            (byte)control,
            (byte)value
        );
    }

    private static void sendRaw(
            MidiReceiver r,
            byte a, byte b, byte c) {

        if (r == null)
            return;

        try {

            r.send(
                new byte[]{a, b, c},
                0, 3, 0
            );

        } catch (IOException ignored) {}
    }

    @Override
    public void onDestroy() {

        synchronized (lock) {

            output = null;
            clients = 0;
        }

        super.onDestroy();
    }
}