package io.cockpit.pocket;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;

public final class RelayKeySmoke {
  private static void check(boolean ok) {
    if (!ok) throw new AssertionError();
  }

  public static void main(String[] args) throws Exception {
    KeyGenerator generator = KeyGenerator.getInstance("AES");
    generator.init(256);
    SecretKey key = generator.generateKey();
    byte[] originalPool = RelayKey.legacyAad(Collections.singletonList("account-a"));
    byte[] changedPool = RelayKey.legacyAad(Arrays.asList("account-b", "account-a"));
    Cipher old = Cipher.getInstance("AES/GCM/NoPadding");
    old.init(Cipher.ENCRYPT_MODE, key);
    old.updateAAD(originalPool);
    byte[] oldBody = old.doFinal("cp-fixture".getBytes(StandardCharsets.UTF_8));
    String migrated = RelayKey.open(key, old.getIV(), oldBody, originalPool);
    try {
      RelayKey.open(key, old.getIV(), oldBody, changedPool);
      throw new AssertionError("legacy pool binding missing");
    } catch (AEADBadTagException expected) {
    }
    RelayKey.Sealed fixed = RelayKey.seal(key, migrated);
    check(RelayKey.open(key, fixed.iv, fixed.body, RelayKey.FIXED_AAD).equals("cp-fixture"));
    fixed.body[0] ^= 1;
    try {
      RelayKey.open(key, fixed.iv, fixed.body, RelayKey.FIXED_AAD);
      throw new AssertionError("tampering accepted");
    } catch (AEADBadTagException expected) {
    }
    System.out.println("PASS: legacy migration, fixed key envelope, and tamper rejection");
  }
}
