package com.cardlab.android.nfc;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** Validates a well-known NFC Forum URI record without changing any of its bytes. */
final class YotoLink {
    static URI requireSupported(short tnf, byte[] type, byte[] payload) throws IOException {
        if (tnf != 1 || !Arrays.equals(type, new byte[]{'U'}) || payload.length < 2) {
            throw unsupported();
        }
        String prefix = switch (payload[0]) {
            case 0 -> "";
            case 4 -> "https://";
            default -> throw unsupported();
        };
        for (int index = 1; index < payload.length; index++) {
            if (payload[index] < 0) throw unsupported();
        }
        URI uri;
        try {
            uri = new URI(prefix + new String(payload, 1, payload.length - 1, StandardCharsets.US_ASCII));
        } catch (URISyntaxException malformed) {
            // The parser exception contains the private URL. Keep it out of diagnostics.
            throw unsupported();
        }
        String path = uri.getRawPath();
        if (!"https".equals(uri.getScheme()) || !"yoto.io".equalsIgnoreCase(uri.getRawAuthority())
                || path == null || !path.matches("/[A-Za-z0-9]+") || uri.getRawFragment() != null) {
            throw unsupported();
        }
        return uri;
    }

    private static IOException unsupported() {
        return new IOException("Unsupported card content. Expected a valid HTTPS Yoto short link.");
    }

    private YotoLink() {}
}
