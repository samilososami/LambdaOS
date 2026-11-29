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

/** Tiqiaa TView bulk protocol (VID 10c4/045e, PID 8468).
 *
 * The transmitter uses ST...EN command frames. Before sending timings it needs
 * an IDLE ('L') and SEND ('S') command, then a DATA ('D') command containing
 * 16us ticks, followed by IDLE again. Each report uses a 5-byte header and
 * 56-byte fragments. This is transmit-only; learning is separate. */
final class UsbIrTransport {
    static final String ACTION_PERMISSION = "org.lambdaproject.lambda.IR_USB_PERMISSION";
    private static final int PID = 0x8468;
    private static final int VID_1 = 0x10c4;
    private static final int VID_2 = 0x045e;
    private static final int CHUNK = 0x38;
    private static int commandId = 0;
    private static int packetIndex = 0;

    private UsbIrTransport() {}

    static boolean isTiqiaa(UsbDevice device) {
        if (device == null || device.getProductId() != PID) return false;
        return device.getVendorId() == VID_1 || device.getVendorId() == VID_2;
    }

    static synchronized String transmit(UsbManager manager, UsbDevice device, int frequency, int[] pattern) {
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
            if (!command(connection, endpoints, 'L', null)) return "El adaptador IR no aceptó IDLE.";
            if (!command(connection, endpoints, 'S', null)) return "El adaptador IR no aceptó SEND.";
            try { Thread.sleep(80); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            byte[] data = new byte[1 + encodedLength(pattern)];
            data[0] = 0;
            int at = 1;
            for (int i = 0; i < pattern.length; i++) {
                int ticks = Math.max(1, Math.abs(pattern[i]) / 16);
                boolean mark = (i & 1) == 0;
                while (ticks > 0) {
                    int part = Math.min(0x7f, ticks);
                    ticks -= part;
                    data[at++] = (byte)(part | (mark ? 0x80 : 0));
                }
            }
            if (!command(connection, endpoints, 'D', data)) return "El adaptador IR no aceptó los timings.";
            try { Thread.sleep(80); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            command(connection, endpoints, 'L', null);
            return null;
        } catch (Exception error) {
            return "USB IR: " + (error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage());
        } finally {
            if (claimed != null) try { connection.releaseInterface(claimed); } catch (Exception ignored) {}
            try { connection.close(); } catch (Exception ignored) {}
        }
    }

    private static int encodedLength(int[] pattern) {
        int length = 0;
        for (int i = 0; i < pattern.length; i++) {
            int ticks = Math.max(1, Math.abs(pattern[i]) / 16);
            length += (ticks + 0x7e) / 0x7f;
        }
        return length;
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

    private static boolean command(UsbDeviceConnection connection, Endpoints endpoints, char type, byte[] payload) {
        int id = ++commandId;
        int packet = ++packetIndex;
        commandId = id;
        packetIndex = packet;
        ByteArrayOutputStream inner = new ByteArrayOutputStream();
        inner.write(id);
        inner.write(type);
        if (payload != null) inner.write(payload, 0, payload.length);
        ByteArrayOutputStream frame = new ByteArrayOutputStream();
        frame.write('S'); frame.write('T');
        byte[] innerBytes = inner.toByteArray();
        frame.write(innerBytes, 0, innerBytes.length);
        frame.write('E'); frame.write('N');
        byte[] all = frame.toByteArray();
        int fragments = (all.length + CHUNK - 1) / CHUNK;
        for (int i = 0; i < fragments; i++) {
            int offset = i * CHUNK;
            int take = Math.min(CHUNK, all.length - offset);
            byte[] out = new byte[5 + take];
            out[0] = 0x02;
            out[1] = (byte)(take + 3);
            out[2] = (byte)packet;
            out[3] = (byte)fragments;
            out[4] = (byte)(i + 1);
            System.arraycopy(all, offset, out, 5, take);
            if (!write(connection, endpoints.out, out)) return false;
        }
        drain(connection, endpoints.in);
        return true;
    }

    private static boolean write(UsbDeviceConnection connection, UsbEndpoint endpoint, byte[] data) {
        int written = connection.bulkTransfer(endpoint, data, data.length, 800);
        Log.i("LambdaIR", "bulk out " + written + "/" + data.length);
        return written == data.length;
    }

    private static void drain(UsbDeviceConnection connection, UsbEndpoint endpoint) {
        byte[] buffer = new byte[Math.max(64, endpoint.getMaxPacketSize())];
        for (int i = 0; i < 8; i++) {
            int read = connection.bulkTransfer(endpoint, buffer, buffer.length, 30);
            if (read <= 0) break;
        }
    }
}
