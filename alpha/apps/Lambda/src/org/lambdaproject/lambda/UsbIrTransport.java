package org.lambdaproject.lambda;

import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.util.Log;

import java.util.Arrays;

/** Tiqiaa Tview bulk transport, following the vendor capture flow:
 * poll (ST seq L EN) -> send-header (ST seq S EN) -> IR data
 * (ST seq D freqIndex RLE EN) -> wait for the post-emission reply.
 * Reports are 61-byte HID output frames; control frame cmd byte is literal 1/2,
 * data frames use a shared 1..15 cmd id, and the ST sequence advances globally. */
final class UsbIrTransport {
    static final String ACTION_PERMISSION = "org.lambdaproject.lambda.IR_USB_PERMISSION";
    private static final int PID = 0x8468;
    private static final int VID_1 = 0x10c4;
    private static final int VID_2 = 0x045e;
    private static final int CHUNK = 0x38;
    private static final int REPORT = 61;
    private static int sequence = 0;
    private static int commandId = 0;
    private static UsbDeviceConnection sessionConnection;
    private static UsbDevice sessionDevice;
    private static Endpoints sessionEndpoints;
    private static final int[] CARRIERS = {
        38000,37900,37917,36000,40000,39700,35750,36400,36700,37000,
        37700,38380,38400,38462,38740,39200,42000,43600,44000,33000,
        33500,34000,34500,35000,40500,41000,41500,42500,43000,45000
    };

    private UsbIrTransport() {}

    static boolean isTiqiaa(UsbDevice device) {
        return device != null && device.getProductId() == PID
            && (device.getVendorId() == VID_1 || device.getVendorId() == VID_2);
    }

    static synchronized String transmit(UsbManager manager, UsbDevice device, int frequency, int[] pattern) {
        if (manager == null || device == null) return "Adaptador IR no disponible.";
        if (!manager.hasPermission(device)) return "Permiso USB pendiente para el adaptador IR.";
        if (pattern == null || pattern.length < 4 || pattern.length % 2 != 0) return "Patrón IR inválido.";
        try {
            if (sessionConnection == null || sessionDevice == null || !sessionDevice.getDeviceName().equals(device.getDeviceName())) {
                closeSession();
                sessionConnection = manager.openDevice(device);
                if (sessionConnection == null) return "No se pudo abrir el adaptador IR.";
                sessionEndpoints = findEndpoints(device);
                if (sessionEndpoints == null) { closeSession(); return "El adaptador no expone endpoints bulk compatibles."; }
                if (!sessionConnection.claimInterface(sessionEndpoints.interface_, true)) {
                    closeSession(); return "No se pudo reclamar la interfaz USB IR.";
                }
                sessionDevice = device;
            }
            // Vendor flow: poll (may repeat), then send-header. The send-header must ACK.
            for (int i = 0; i < 1; i++) {
                writeControl(sessionConnection, sessionEndpoints, (byte)0x01, 'L');
                waitReply(sessionConnection, sessionEndpoints, 500);
            }
            writeControl(sessionConnection, sessionEndpoints, (byte)0x02, 'S');
            if (!waitReply(sessionConnection, sessionEndpoints, 500)) {
                closeSession();
                return "El adaptador IR no confirmó SEND; reconecta el dongle.";
            }
            byte[] payload = irPayload(pattern, frequencyIndex(frequency));
            int id = nextCommandId();
            int frames = (payload.length + CHUNK - 1) / CHUNK;
            for (int i = 0; i < frames; i++) {
                int offset = i * CHUNK;
                int take = Math.min(CHUNK, payload.length - offset);
                byte[] frame = new byte[5 + take];
                frame[0] = 0x02;
                frame[1] = (byte)(take + 3);
                frame[2] = (byte)id;
                frame[3] = (byte)frames;
                frame[4] = (byte)(i + 1);
                System.arraycopy(payload, offset, frame, 5, take);
                if (!writeReport(sessionConnection, sessionEndpoints.out, frame)) {
                    closeSession();
                    return "Falló la escritura de los timings IR.";
                }
            }
            if (!waitReply(sessionConnection, sessionEndpoints, 3000)) {
                return "IR enviado, pero el dongle no confirmó la emisión.";
            }
            return null;
        } catch (Exception error) {
            closeSession();
            return "USB IR: " + (error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage());
        }
    }

    private static int nextSequence() {
        sequence = (sequence + 1) & 0xff;
        if (sequence == 0) sequence = 1;
        return sequence;
    }

    private static int nextCommandId() {
        commandId = commandId + 1;
        if (commandId >= 0x10) commandId = 1;
        return commandId;
    }

    private static void writeControl(UsbDeviceConnection connection, Endpoints endpoints, byte headerId, char letter) {
        int seq = nextSequence();
        byte[] frame = new byte[] {0x02,0x09,headerId,0x01,0x01,'S','T',(byte)seq,(byte)letter,'E','N'};
        if (!writeReport(connection, endpoints.out, frame)) throw new IllegalStateException("control write failed");
    }

    private static boolean waitReply(UsbDeviceConnection connection, Endpoints endpoints, long timeoutMs) {
        byte[] buffer = new byte[64];
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            int read = connection.bulkTransfer(endpoints.in, buffer, buffer.length, 150);
            if (read > 0) {
                Log.i("LambdaIR", "reply " + read + " bytes: " + hex(buffer, Math.min(read, 16)));
                return true;
            }
        }
        Log.w("LambdaIR", "no reply");
        return false;
    }

    private static byte[] irPayload(int[] pattern, int frequencyIndex) {
        java.io.ByteArrayOutputStream body = new java.io.ByteArrayOutputStream();
        body.write('S'); body.write('T'); body.write(nextSequence()); body.write('D');
        body.write(frequencyIndex & 0xff);
        for (int i = 0; i < pattern.length; i++) {
            boolean mark = (i & 1) == 0;
            int units = Math.max(1, (Math.abs(pattern[i]) + 8) >> 4);
            while (units > 0x7f) {
                body.write(mark ? 0xff : 0x7f);
                units -= 0x7f;
            }
            body.write((mark ? 0x80 : 0x00) | (units & 0x7f));
        }
        body.write('E'); body.write('N');
        return body.toByteArray();
    }

    private static int frequencyIndex(int hz) {
        if (hz < 1000) return 0;
        int best = 0, distance = Integer.MAX_VALUE;
        for (int i = 0; i < CARRIERS.length; i++) {
            int d = Math.abs(CARRIERS[i] - hz);
            if (d < distance) { best = i; distance = d; }
        }
        return best;
    }

    private static boolean writeReport(UsbDeviceConnection connection, UsbEndpoint endpoint, byte[] data) {
        byte[] report = data.length == REPORT ? data : Arrays.copyOf(data, REPORT);
        int written = connection.bulkTransfer(endpoint, report, report.length, 800);
        Log.i("LambdaIR", "bulk out " + written + "/" + report.length + " logical=" + data.length);
        return written == report.length;
    }

    private static String hex(byte[] data, int length) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < length; i++) out.append(String.format("%02x", data[i] & 0xff));
        return out.toString();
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
            UsbEndpoint out = null, in = null;
            for (int e = 0; e < intf.getEndpointCount(); e++) {
                UsbEndpoint ep = intf.getEndpoint(e);
                if (ep.getType() != UsbConstants.USB_ENDPOINT_XFER_BULK) continue;
                if (ep.getDirection() == UsbConstants.USB_DIR_OUT && out == null) out = ep;
                if (ep.getDirection() == UsbConstants.USB_DIR_IN && in == null) in = ep;
            }
            if (out != null && in != null) return new Endpoints(intf, out, in);
        }
        return null;
    }

    static synchronized void close() { closeSession(); }

    private static void closeSession() {
        if (sessionConnection != null) {
            try { if (sessionEndpoints != null) sessionConnection.releaseInterface(sessionEndpoints.interface_); } catch (Exception ignored) {}
            try { sessionConnection.close(); } catch (Exception ignored) {}
        }
        sessionConnection = null; sessionDevice = null; sessionEndpoints = null;
    }
}
