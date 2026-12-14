package cn.tongwang.cam;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import java.nio.charset.StandardCharsets;

/** Only the encrypted PIN and its IV are persisted. The AES key stays in Android Keystore. */
final class PinStore {
    private static final String ALIAS = "tongwang.local.pin.v1";
    private final SharedPreferences prefs;

    PinStore(Context ctx) { prefs=ctx.getSharedPreferences("access", Context.MODE_PRIVATE); }
    boolean fixed() { return prefs.getBoolean("fixed",false); }
    boolean saved() { return prefs.contains("pin") && prefs.contains("iv"); }

    private SecretKey key(boolean create) throws Exception {
        KeyStore store=KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (store.containsAlias(ALIAS)) return (SecretKey)store.getKey(ALIAS,null);
        if (!create) throw new IllegalStateException("Missing PIN key");
        KeyGenerator gen=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return gen.generateKey();
    }

    // All encryption, decryption and disk writes run on MainActivity's serial I/O executor.
    String current() throws Exception {
        if (!fixed()) return null;
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        byte[] iv=Base64.decode(prefs.getString("iv",""),Base64.NO_WRAP);
        cipher.init(Cipher.DECRYPT_MODE,key(false),new GCMParameterSpec(128,iv));
        byte[] decoded=cipher.doFinal(Base64.decode(prefs.getString("pin",""),Base64.NO_WRAP));
        String pin=new String(decoded,StandardCharsets.US_ASCII);
        if (!pin.matches("[0-9]{6}")) throw new IllegalStateException("Invalid stored PIN");
        return pin;
    }

    void save(boolean fixed, String replacement, boolean forget) throws Exception {
        SharedPreferences.Editor e=prefs.edit().putBoolean("fixed",fixed);
        if (forget) {
            if (fixed) throw new IllegalArgumentException();
            e.remove("iv").remove("pin");
        } else if (fixed && !replacement.isEmpty()) {
            if (!replacement.matches("[0-9]{6}")) throw new IllegalArgumentException();
            Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE,key(true));
            byte[] encrypted=cipher.doFinal(replacement.getBytes(StandardCharsets.US_ASCII));
            e.putString("iv",Base64.encodeToString(cipher.getIV(),Base64.NO_WRAP));
            e.putString("pin",Base64.encodeToString(encrypted,Base64.NO_WRAP));
        } else if (fixed && !saved()) throw new IllegalArgumentException();
        if (!e.commit()) throw new java.io.IOException("Cannot persist PIN settings");
    }
}
