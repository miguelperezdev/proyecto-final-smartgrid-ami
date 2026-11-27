package co.edu.icesi.ami.distribuida.util;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/** Huellas de claves con PBKDF2 y sal por usuario. Formato: {@code iteraciones:sal:huella} (Base64). */
public final class Claves {

    private static final int ITERACIONES = 120_000;
    private static final int BITS = 256;

    private Claves() {
    }

    public static String huella(String clave) {
        byte[] sal = new byte[16];
        new SecureRandom().nextBytes(sal);
        Base64.Encoder b64 = Base64.getEncoder();
        return ITERACIONES + ":" + b64.encodeToString(sal) + ":" + b64.encodeToString(derivar(clave, sal, ITERACIONES));
    }

    /** Comparacion en tiempo constante. */
    public static boolean verificar(String clave, String huella) {
        String[] partes = huella.split(":");
        Base64.Decoder b64 = Base64.getDecoder();
        return MessageDigest.isEqual(b64.decode(partes[2]),
                derivar(clave, b64.decode(partes[1]), Integer.parseInt(partes[0])));
    }

    private static byte[] derivar(String clave, byte[] sal, int iteraciones) {
        try {
            PBEKeySpec spec = new PBEKeySpec(clave.toCharArray(), sal, iteraciones, BITS);
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
