package org.assimbly.util;

import org.jasypt.encryption.pbe.StandardPBEStringEncryptor;
import org.jasypt.iv.RandomIvGenerator;

import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class EncryptionUtil {

    private final StandardPBEStringEncryptor textEncryptor = new StandardPBEStringEncryptor();
    private static final int SALT_LENGTH = 16; // Length of the salt in bytes
    private static final int IV_LENGTH = 12; // GCM recommended nonce length in bytes
    private static final int GCM_TAG_LENGTH_BITS = 128;
    // Why: same marker as the tenantvariables component, so both write and read one format.
    private static final String GCM_MARKER = "GCM";
    private final String password;

    public static final String CIPHER_ALGORITHM = "AES";
    public static final String CIPHER_TRANSFORMATION = "AES/GCM/NoPadding";
    /** Legacy transform kept only so existing ENC(salt|iv|ciphertext) values still decrypt. */
    private static final String LEGACY_CIPHER_TRANSFORMATION = "AES/CBC/PKCS5Padding";
    public static final String KEY_DERIVATION_ALGORITHM = "PBKDF2WithHmacSHA1";
    public static final int PBKDF2_ITERATIONS = 10000;
    public static final int KEY_LENGTH_BITS = 256;

    public static final String PBE_ALGORITHM = "PBEWithHMACSHA512AndAES_256";

    public static final String ENCODE_PREFIX = "ENC(";
    public static final String ENCODE_PREFIX_REGEX = "ENC\\([^)]*\\)";
    public static final String ENCODE_SUFFIX = ")";
    private static final Pattern ENCODED_VALUE_PATTERN = Pattern.compile(ENCODE_PREFIX_REGEX);

    private static final SecureRandom secureRandom = new SecureRandom();

    public EncryptionUtil(String password, String algorithm) {
        this.password = password;
        this.textEncryptor.setPassword(password);
        this.textEncryptor.setAlgorithm(algorithm);
        this.textEncryptor.setIvGenerator(new RandomIvGenerator());
    }

    public EncryptionUtil(String password) {
        this(password, PBE_ALGORITHM);
    }

    public StandardPBEStringEncryptor getTextEncryptor() {
        return textEncryptor;
    }

    public String encrypt(String plainText) {
        // If the value is already encrypted, do not encrypt again and return
        if (plainText.startsWith(ENCODE_PREFIX) && plainText.endsWith(ENCODE_SUFFIX)) {
            return plainText;
        }

        // Generate random salt
        byte[] salt = new byte[SALT_LENGTH];
        secureRandom.nextBytes(salt);

        // Generate random IV / nonce
        byte[] iv = new byte[IV_LENGTH];
        secureRandom.nextBytes(iv);

        // Generate key from password and salt
        SecretKeySpec secretKey = new SecretKeySpec(generateKey(password, salt), CIPHER_ALGORITHM);

        // Encrypt the plain text
        byte[] encryptedBytes = encryptWithIv(secretKey, iv, plainText);

        // Encode the salt, IV, and encrypted text
        Base64.Encoder encoder = Base64.getEncoder();
        String encodedSalt = encoder.encodeToString(salt);
        String encodedIv = encoder.encodeToString(iv);
        String encodedEncryptedText = encoder.encodeToString(encryptedBytes);

        // Concatenate and return
        return String.format("%s%s|%s|%s|%s%s", ENCODE_PREFIX, GCM_MARKER, encodedSalt, encodedIv, encodedEncryptedText, ENCODE_SUFFIX);
    }

    public String decrypt(String encryptedText) {
        // Validate and extract components
        if (!encryptedText.startsWith(ENCODE_PREFIX) || !encryptedText.endsWith(ENCODE_SUFFIX)) {
            throw new IllegalArgumentException("Invalid encrypted text format.");
        }

        String contents = encryptedText.substring(4, encryptedText.length() - 1);
        String[] parts = contents.split("\\|");

        // Current format: ENC(GCM|salt|iv|ciphertext). Unmarked format: ENC(salt|iv|ciphertext)
        boolean marked = parts.length == 4 && GCM_MARKER.equals(parts[0]);
        if (!marked && parts.length != 3) {
            throw new IllegalArgumentException("Invalid encrypted text format.");
        }
        int offset = marked ? 1 : 0;

        Base64.Decoder decoder = Base64.getDecoder();
        byte[] salt = decoder.decode(parts[offset]);
        byte[] iv = decoder.decode(parts[offset + 1]);
        byte[] encryptedBytes = decoder.decode(parts[offset + 2]);

        // Generate key from password and salt
        SecretKeySpec secretKey = new SecretKeySpec(generateKey(password, salt), CIPHER_ALGORITHM);

        // Why: unmarked values are either legacy AES/CBC (16-byte IV) or AES/GCM written before the marker existed (12-byte IV).
        boolean gcm = marked || iv.length == IV_LENGTH;
        return decryptWithIv(secretKey, iv, encryptedBytes, gcm);
    }


    /**
     * Replaces every ENC(...) value inside a text, such as a step or a url, with what the replacer returns for it.
     * The caller decides how to decrypt, escape and report a failure.
     */
    public static String replaceEncryptedValues(String text, UnaryOperator<String> replacer) {
        if (text == null || !text.contains(ENCODE_PREFIX)) {
            return text;
        }
        Matcher matcher = ENCODED_VALUE_PATTERN.matcher(text);
        return matcher.replaceAll(match -> Matcher.quoteReplacement(replacer.apply(match.group())));
    }

    private byte[] generateKey(String password, byte[] salt) {
        try {
            PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, PBKDF2_ITERATIONS, KEY_LENGTH_BITS);
            SecretKeyFactory factory = SecretKeyFactory.getInstance(KEY_DERIVATION_ALGORITHM);
            return factory.generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Key generation failed.", e);
        }
    }

    private byte[] encryptWithIv(SecretKeySpec secretKey, byte[] iv, String plainText) {
        try {
            Cipher cipher = Cipher.getInstance(CIPHER_TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, secretKey, new GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv));
            return cipher.doFinal(plainText.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Encryption failed.", e);
        }
    }

    private String decryptWithIv(SecretKeySpec secretKey, byte[] iv, byte[] encryptedBytes, boolean gcm) {
        try {
            return gcm ? decryptGcm(secretKey, iv, encryptedBytes) : decryptLegacyCbc(secretKey, iv, encryptedBytes);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Decryption failed.", e);
        }
    }

    private static String decryptGcm(SecretKeySpec secretKey, byte[] iv, byte[] encryptedBytes) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance(CIPHER_TRANSFORMATION);
        cipher.init(Cipher.DECRYPT_MODE, secretKey, new GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv));
        return new String(cipher.doFinal(encryptedBytes), StandardCharsets.UTF_8);
    }

    /** Decrypts values written before the switch to AES/GCM/NoPadding. */
    private static String decryptLegacyCbc(SecretKeySpec secretKey, byte[] iv, byte[] encryptedBytes) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance(LEGACY_CIPHER_TRANSFORMATION); // NOSONAR java:S5542 - legacy decrypt only
        cipher.init(Cipher.DECRYPT_MODE, secretKey, new IvParameterSpec(iv));
        return new String(cipher.doFinal(encryptedBytes), StandardCharsets.UTF_8);
    }

}
