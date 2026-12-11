package com.societix.filestorage.internal;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.UUID;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * HMAC-SHA256 signer for download links. The signature binds the file id, the owning Society, and
 * the expiry, so a link cannot be reused for another file or Society or kept alive past its expiry.
 * With no configured key, a random per-process key is used (links then do not survive a restart,
 * which is acceptable for links of at most 15 minutes).
 */
@Component
class DownloadLinkSigner {

    private final SecretKeySpec key;

    DownloadLinkSigner(@Value("${societix.files.signing-key:}") String configuredKey) {
        byte[] bytes;
        if (configuredKey == null || configuredKey.isBlank()) {
            bytes = new byte[32];
            new SecureRandom().nextBytes(bytes);
        } else {
            bytes = configuredKey.getBytes(StandardCharsets.UTF_8);
        }
        this.key = new SecretKeySpec(bytes, "HmacSHA256");
    }

    String sign(UUID fileId, UUID societyId, long expiresAtEpochSeconds) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            byte[] sig = mac.doFinal((fileId + "|" + societyId + "|" + expiresAtEpochSeconds)
                    .getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(sig);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Could not sign download link", e);
        }
    }

    boolean verify(UUID fileId, UUID societyId, long expiresAtEpochSeconds, String signature) {
        if (signature == null) {
            return false;
        }
        byte[] expected = sign(fileId, societyId, expiresAtEpochSeconds).getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(expected, signature.getBytes(StandardCharsets.UTF_8));
    }
}
