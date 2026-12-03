package playtalk.server.room;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * 비밀 채팅방 비밀번호. 계정 비밀번호와 마찬가지로 그대로 저장하지 않고,
 * 방마다 다른 무작위 salt를 붙여 SHA-256으로 해시한 값만 보관한다.
 */
final class RoomPassword {

    private static final SecureRandom RANDOM = new SecureRandom();

    private RoomPassword() {
    }

    /** @return {salt, hash} */
    static String[] create(String password) {
        byte[] salt = new byte[16];
        RANDOM.nextBytes(salt);
        String saltText = Base64.getEncoder().encodeToString(salt);
        return new String[]{saltText, hash(saltText, password)};
    }

    static boolean verify(String salt, String hash, String password) {
        if (salt == null || hash == null || password == null) return false;
        return MessageDigest.isEqual(
                hash(salt, password).getBytes(StandardCharsets.US_ASCII),
                hash.getBytes(StandardCharsets.US_ASCII));
    }

    private static String hash(String salt, String password) {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            sha.update(salt.getBytes(StandardCharsets.US_ASCII));
            sha.update(password.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(sha.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e); // 모든 JDK에 SHA-256이 있으므로 일어나지 않음
        }
    }
}
