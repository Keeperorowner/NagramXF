package com.exteragram.messenger.ai;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Stores one encrypted search API key per provider in the no-backup directory.
 * Each provider gets its own AndroidKeyStore alias and file, so adding providers
 * never affects the keys already stored.
 */
public final class AiSearchKeyStore {
    public static final int PROVIDER_EXA = 0;
    public static final int PROVIDER_TAVILY = 1;
    public static final int PROVIDER_FIRECRAWL = 2;
    public static final int PROVIDER_KEENABLE = 3;
    public static final int PROVIDER_PARALLEL = 4;
    public static final int PROVIDER_COUNT = 5;

    private static final String ALIAS_PREFIX = "ai_search_key_v2_";
    private static final String LEGACY_ALIAS = "ai_search_exa_key_v1";
    private static final int IV_LENGTH = 12;
    private static final int MAX_KEY_LENGTH = 256;
    private static final int MAX_FILE_LENGTH = 512;

    private AiSearchKeyStore() {}

    private static String alias(int provider) {
        if (provider < 0 || provider >= PROVIDER_COUNT) {
            throw new IllegalArgumentException("Unknown search provider");
        }
        return ALIAS_PREFIX + provider;
    }

    private static AtomicFile file(Context context, int provider) {
        return new AtomicFile(new File(context.getNoBackupFilesDir(), alias(provider)));
    }

    public static boolean isConfigured(Context context, int provider) {
        return file(context, provider).getBaseFile().isFile()
                || (provider == PROVIDER_EXA && legacyFile(context).getBaseFile().isFile());
    }

    private static AtomicFile legacyFile(Context context) {
        return new AtomicFile(new File(context.getNoBackupFilesDir(), LEGACY_ALIAS));
    }

    public static synchronized String read(Context context, int provider)
            throws GeneralSecurityException, IOException {
        String value = readAlias(context, alias(provider), file(context, provider));
        if (value != null || provider != PROVIDER_EXA) {
            return value;
        }
        // The Exa key used to be the only search credential; move it to its per-provider slot.
        value = readAlias(context, LEGACY_ALIAS, legacyFile(context));
        if (value != null && isValid(value)) {
            save(context, PROVIDER_EXA, value);
            try {
                deleteAlias(LEGACY_ALIAS, legacyFile(context));
            } catch (GeneralSecurityException | IOException ignored) {
                // The copy already succeeded; a leftover legacy entry is harmless.
            }
        }
        return value;
    }

    private static String readAlias(Context context, String alias, AtomicFile storage)
            throws GeneralSecurityException, IOException {
        byte[] bytes;
        try (var input = storage.openRead()) {
            bytes = new byte[MAX_FILE_LENGTH];
            int length = 0;
            for (int read; length < bytes.length && (read = input.read(bytes, length, bytes.length - length)) > 0; ) {
                length += read;
            }
            if (length <= IV_LENGTH + 16 || length == bytes.length) {
                throw new IOException("Invalid search credential file");
            }
            SecretKey key = (SecretKey) keyStore().getKey(alias, null);
            if (key == null) throw new GeneralSecurityException("Search credential key unavailable");
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, bytes, 0, IV_LENGTH));
            return new String(cipher.doFinal(bytes, IV_LENGTH, length - IV_LENGTH), StandardCharsets.UTF_8);
        } catch (FileNotFoundException e) {
            return null;
        }
    }

    public static boolean isValid(String value) {
        if (value == null || value.isEmpty() || value.length() > MAX_KEY_LENGTH) return false;
        for (int i = 0; i < value.length(); i++) {
            if (value.charAt(i) < 0x21 || value.charAt(i) > 0x7e) return false;
        }
        return true;
    }

    public static synchronized void save(Context context, int provider, String value)
            throws GeneralSecurityException, IOException {
        if (!isValid(value)) throw new IllegalArgumentException("Invalid search credential");
        String alias = alias(provider);
        KeyStore store = keyStore();
        SecretKey key = (SecretKey) store.getKey(alias, null);
        if (key == null) {
            KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            generator.init(new KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build());
            key = generator.generateKey();
        }
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key);
        byte[] iv = cipher.getIV();
        if (iv.length != IV_LENGTH) throw new GeneralSecurityException("Unexpected credential IV length");
        byte[] payload = cipher.doFinal(value.getBytes(StandardCharsets.UTF_8));
        AtomicFile storage = file(context, provider);
        FileOutputStream output = storage.startWrite();
        try {
            output.write(iv);
            output.write(payload);
            storage.finishWrite(output);
        } catch (IOException e) {
            storage.failWrite(output);
            throw e;
        }
    }

    public static synchronized void clear(Context context, int provider)
            throws GeneralSecurityException, IOException {
        deleteAlias(alias(provider), file(context, provider));
        if (provider == PROVIDER_EXA) {
            deleteAlias(LEGACY_ALIAS, legacyFile(context));
        }
    }

    private static void deleteAlias(String alias, AtomicFile storage)
            throws GeneralSecurityException, IOException {
        // Remove the ciphertext first: a failure in between must not leave an unreadable credential.
        storage.delete();
        KeyStore store = keyStore();
        if (store.containsAlias(alias)) {
            store.deleteEntry(alias);
        }
    }

    private static KeyStore keyStore() throws GeneralSecurityException, IOException {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        return store;
    }
}
