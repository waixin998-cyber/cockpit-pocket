package io.cockpit.pocket;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.List;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import org.json.JSONArray;

/** Versioned, installation-wide key envelope; not bound to the upstream account selection. */
final class RelayKey {
  static final byte[] FIXED_AAD = "cockpit-pocket:relay:v2".getBytes(StandardCharsets.UTF_8);

  static byte[] legacyAad(List<String> pool) {
    return ("relay:" + new JSONArray(pool)).getBytes(StandardCharsets.UTF_8);
  }

  static final class Sealed {
    final byte[] iv, body;

    Sealed(byte[] iv, byte[] body) {
      this.iv = iv;
      this.body = body;
    }
  }

  static Sealed seal(SecretKey key, String value) throws GeneralSecurityException {
    Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
    cipher.init(Cipher.ENCRYPT_MODE, key);
    cipher.updateAAD(FIXED_AAD);
    return new Sealed(cipher.getIV(), cipher.doFinal(value.getBytes(StandardCharsets.UTF_8)));
  }

  static String open(SecretKey key, byte[] iv, byte[] body, byte[] aad)
      throws GeneralSecurityException {
    Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
    cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
    cipher.updateAAD(aad);
    return new String(cipher.doFinal(body), StandardCharsets.UTF_8);
  }
}
