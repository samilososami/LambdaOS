package org.lambdaproject.lambda;

import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.util.Locale;

/** Clean-room implementation of the documented Tiqiaa TView bulk framing
 *  (VID 10c4/045e, PID 8468). IR timing units are microseconds.
 *  This is a transmit-only transport; learning is not enabled here. */
final class UsbIrTransport {
    static final String ACTION_PERMISSION = "org.lambdaproject.lambda.IR_USB_PERMISSION";
    private static final int PID = 0x8468;
    private static final int VID_1 = 0x10c4;
    private static final int VID_2 = 0x045e;

    private UsbIrTransport() {}

    static boolean isTiqiaa(UsbDevice device) {
        if (device == null || device.getProductId() != PID) return false;
        return device.getVendorId() == VID_1 || device.getVendorId() == VID_2;
    }

    static String transmit(UsbManager manager, UsbDevice device, int frequency, int[] pattern) {
        if (manager == null || device == null) return "Adaptador IR no disponible.";
        if (!manager.hasPermission(device)) return "Permiso USB pendiente para el adaptador IR.";
        if (pattern == null || pattern.length < 4 || pattern.length % 2 != 0) return "Patrón IR inválido.";
        UsbDeviceConnection connection = manager.openDevice(device);
        if (connection == null) return "No se pudo abrir el adaptador IR.";
        UsbInterface claimed = null;
        try {
            Endpoints endpoints = findEndpoints(device);
            if (endpoints == null) return "El adaptador no expone endpoints bulk compatibles.";
            claimed = endpoints.interface_;
            if (!connection.claimInterface(claimed, true)) return "No se pudo reclamar la interfaz USB IR.";
            drain(connection, endpoints.in);
            Sequencer seq = new Sequencer();
            if (!write(connection, endpoints.out, handshake(seq)) )
                return "El adaptador IR no aceptó el handshake.";
            int[] normalized = normalize(pattern);
            for (byte[] frame : frames(normalized, seq)) {
                if (!write(connection, endpoints.out, frame)) return "Falló la escritura de un bloque IR.";
            }
            long totalUs = 0;
            for (int value : normalized) totalUs += Math.max(0, value);
            try { Thread.sleep(Math.max(3, totalUs / 1000 + 2)); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            drain(connection, endpoints.in);
            return null;
        } catch (Exception error) {
            return "USB IR: " + (error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage());
        } finally {
            if (claimed != null) try { connection.releaseInterface(claimed); } catch (Exception ignored) {}
            try { connection.close(); } catch (Exception ignored) {}
        }
    }

    private static final class Endpoints {
        final UsbInterface interface_;
        final UsbEndpoint out;
        final UsbEndpoint in;
        Endpoints(UsbInterface i, UsbEndpoint o, UsbEndpoint n) { interface_=i; out=o; in=n; }
    }

    private static Endpoints findEndpoints(UsbDevice device) {
        for (int i = 0; i < device.getInterfaceCount(); i++) {
            UsbInterface intf = device.getInterface(i);
            UsbEndpoint out = null;
            UsbEndpoint in = null;
            for (int e = 0; e < intf.getEndpointCount(); e++) {
                UsbEndpoint endpoint = intf.getEndpoint(e);
                if (endpoint.getType() != UsbConstants.USB_ENDPOINT_XFER_BULK) continue;
                if (endpoint.getDirection() == UsbConstants.USB_DIR_OUT && out == null) out = endpoint;
                if (endpoint.getDirection() == UsbConstants.USB_DIR_IN && in == null) in = endpoint;
            }
            if (out != null && in != null) return new Endpoints(intf, out, in);
        }
        return null;
    }

    private static boolean write(UsbDeviceConnection connection, UsbEndpoint endpoint, byte[] data) {
        int written = connection.bulkTransfer(endpoint, data, data.length, 800);
        Log.i("LambdaIR", "bulk out " + written + "/" + data.length);
        return written == data.length;
    }

    private static void drain(UsbDeviceConnection connection, UsbEndpoint endpoint) {
        byte[] buffer = new byte[Math.max(64, endpoint.getMaxPacketSize())];
        for (int i = 0; i < 8; i++) {
            int read = connection.bulkTransfer(endpoint, buffer, buffer.length, 10);
            if (read <= 0) break;
        }
    }

    private static byte[] handshake(Sequencer seq) {
        int e = seq.nextE();
        int f = seq.nextF();
        return new byte[] { 0x02, 0x09, (byte)e, 0x01, 0x01, 'S', 'T', (byte)f, 'S', 'E', 'N' };
    }

    private static int[] normalize(int[] pattern) {
        int[] out = pattern.clone();
        int last = out[out.length - 1];
        out[out.length - 1] = last > 3000 ? last - 3000 : 10;
        return out;
    }

    private static java.util.List<byte[]> frames(int[] pattern, Sequencer seq) {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write('S'); body.write('T'); body.write(seq.nextF()); body.write('D'); body.write(0);
        for (int i = 0; i < pattern.length; i++) {
            int units = Math.max(1, Math.abs(pattern[i]) / 16);
            boolean on = (i & 1) == 0;
            while (units > 0) {
                int chunk = Math.min(units, 0x7f);
                units -= chunk;
                body.write(chunk | (on ? 0x80 : 0));
            }
        }
        body.write('E'); body.write('N');
        byte[] payload = body.toByteArray();
        int total = Math.max(1, (payload.length + 0x38 - 1) / 0x38);
        int e = seq.nextE();
        java.util.List<byte[]> frames = new java.util.ArrayList<>();
        int offset = 0;
        int index = 1;
        while (offset < payload.length) {
            int take = Math.min(0x38, payload.length - offset);
            byte[] frame = new byte[5 + take];
            frame[0] = 0x02;
            frame[1] = (byte)(take + 3);
            frame[2] = (byte)e;
            frame[3] = (byte)total;
            frame[4] = (byte)index;
            System.arraycopy(payload, offset, frame, 5, take);
            frames.add(frame);
            offset += take;
            index++;
        }
        return frames;
    }

    private static final class Sequencer {
        private int e = 1;
        private int f = 0;
        int nextE() { e = e < 0x0f ? e + 1 : 1; return e; }
        int nextF() { f = f < 0x7f ? f + 1 : 1; return f; }
    }
}
