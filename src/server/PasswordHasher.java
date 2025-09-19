package server;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;

public class PasswordHasher {
    // A server-side secret value (pepper) - in production, this should be stored securely 
    // outside of your code, e.g., in environment variables
    private static final String PEPPER = "zT&C8s#p2!LmN@q7";
    
    // Length of the salt in bytes
    private static final int SALT_LENGTH = 16;
    
    // Number of hash iterations (increases computation time to slow down brute-force attacks)
    private static final int ITERATIONS = 10000;
    
    // Delimiter between salt and hash in the stored password
    private static final String DELIMITER = "$";
    
    /**
     * Generates a random salt.
     * 
     * @return a Base64 encoded salt string
     */
    private static String generateSalt() {
        SecureRandom random = new SecureRandom();
        byte[] salt = new byte[SALT_LENGTH];
        random.nextBytes(salt);
        return Base64.getEncoder().encodeToString(salt);
    }
    
    /**
     * Hashes a password with a given salt and the pepper.
     * 
     * @param password the plain-text password
     * @param salt the Base64 encoded salt
     * @return the hashed password as a Base64 string
     */
    private static String hashPassword(String password, String salt) {
        try {
            // Convert the salt from Base64 to bytes
            byte[] saltBytes = Base64.getDecoder().decode(salt);
            
            // Add the pepper to the password
            String pepperedPassword = password + PEPPER;
            
            // Use SHA-256 algorithm 
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.reset();
            md.update(saltBytes);
            
            // Perform multiple iterations to increase computational cost
            byte[] hashed = md.digest(pepperedPassword.getBytes());
            for (int i = 0; i < ITERATIONS; i++) {
                md.reset();
                hashed = md.digest(hashed);
            }
            
            return Base64.getEncoder().encodeToString(hashed);
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("Failed to hash password", e);
        }
    }
    
    /**
     * Creates a secure password hash with a generated salt.
     * The salt is stored with the hash in the format: salt$hash
     * 
     * @param password the plain-text password to hash
     * @return the combined salt+hash string
     */
    public static String createPasswordHash(String password) {
        String salt = generateSalt();
        String hash = hashPassword(password, salt);
        return salt + DELIMITER + hash;
    }
    
    /**
     * Verifies a password against a stored combined salt+hash.
     * 
     * @param password the plain-text password to verify
     * @param storedValue the stored salt+hash combination
     * @return true if the password matches, false otherwise
     */
    public static boolean verifyPassword(String password, String storedValue) {
        // Split the stored value to get the salt and hash
        String[] parts = storedValue.split("\\" + DELIMITER);
        if (parts.length != 2) {
            // If the stored value doesn't have the expected format, it might be a legacy password
            return password.equals(storedValue);
        }
        
        String salt = parts[0];
        String storedHash = parts[1];
        
        // Compute the hash of the provided password
        String computedHash = hashPassword(password, salt);
        
        // Compare with the stored hash
        return computedHash.equals(storedHash);
    }
    
    /**
     * Migrates a legacy password to the new format
     * 
     * @param legacyPassword the password in plaintext or old format
     * @return the password in the new format (salt$hash)
     */
    public static String migrateLegacyPassword(String legacyPassword) {
        // Check if it's already in the new format
        if (legacyPassword.contains(DELIMITER)) {
            return legacyPassword;
        }
        
        // If it's plaintext, create a new hash
        return createPasswordHash(legacyPassword);
    }
}
