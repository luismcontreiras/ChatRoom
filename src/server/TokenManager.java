package server;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * Manages the creation and validation of session tokens
 */
public class TokenManager {
    private static final TokenManager INSTANCE = new TokenManager();
    
    // Map of token to user ID
    private final Map<String, TokenInfo> tokenMap = new ConcurrentHashMap<>();
    private final SecureRandom random = new SecureRandom();
    
    // Token expiration time in days - increased from 7 to 30 days
    private static final int TOKEN_EXPIRY_DAYS = 30;
    
    // Auto-refresh time in minutes - refresh token when it's accessed if less than this time until expiry
    private static final int AUTO_REFRESH_THRESHOLD_MINUTES = 60;
    
    private TokenManager() {
        // Private constructor for singleton
    }
    
    public static TokenManager getInstance() {
        return INSTANCE;
    }
    
    /**
     * Generate a new session token for a user
     * @param user the authenticated user
     * @return the generated token
     */
    public String generateToken(User user) {
        byte[] tokenBytes = new byte[32];
        random.nextBytes(tokenBytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(tokenBytes);
        
        // Store token with user ID and expiration
        Instant expiry = Instant.now().plus(TOKEN_EXPIRY_DAYS, ChronoUnit.DAYS);
        TokenInfo tokenInfo = new TokenInfo(user.getId(), expiry);
        tokenMap.put(token, tokenInfo);
        
        Logger.log("Token Generated", "Generated session token for user: " + user.getUsername() + 
                   " (expires: " + expiry + ")");
        return token;
    }
    
    /**
     * Validate a session token
     * @param token the token to validate
     * @return the user ID associated with the token, or -1 if invalid
     */
    public int validateToken(String token) {
        TokenInfo info = tokenMap.get(token);
        
        if (info == null) {
            return -1; // Token not found
        }
        
        // Check if token is expired
        if (info.getExpiry().isBefore(Instant.now())) {
            tokenMap.remove(token); // Remove expired token
            Logger.log("Token Expired", "Removed expired token");
            return -1;
        }
        
        // Check if token needs refreshing (less than threshold time until expiry)
        Instant refreshThreshold = Instant.now().plus(AUTO_REFRESH_THRESHOLD_MINUTES, ChronoUnit.MINUTES);
        if (info.getExpiry().isBefore(refreshThreshold)) {
            // Refresh token expiry
            refreshToken(token);
        }
        
        return info.getUserId();
    }
    
    /**
     * Refresh a token's expiration time
     * @param token the token to refresh
     * @return true if token was refreshed, false if token not found
     */
    public boolean refreshToken(String token) {
        TokenInfo info = tokenMap.get(token);
        
        if (info == null) {
            return false; // Token not found
        }
        
        // Update expiration time
        Instant newExpiry = Instant.now().plus(TOKEN_EXPIRY_DAYS, ChronoUnit.DAYS);
        TokenInfo refreshedInfo = new TokenInfo(info.getUserId(), newExpiry);
        tokenMap.put(token, refreshedInfo);
        
        Logger.log("Token Refreshed", "Refreshed token for user ID: " + info.getUserId() + 
                   " (new expiry: " + newExpiry + ")");
        return true;
    }
    
    /**
     * Invalidate a session token (logout)
     * @param token the token to invalidate
     */
    public void invalidateToken(String token) {
        TokenInfo removed = tokenMap.remove(token);
        if (removed != null) {
            Logger.log("Token Invalidated", "Invalidated token for user ID: " + removed.getUserId());
        }
    }
    
    /**
     * Class to store token information
     */
    private static class TokenInfo {
        private final int userId;
        private final Instant expiry;
        
        public TokenInfo(int userId, Instant expiry) {
            this.userId = userId;
            this.expiry = expiry;
        }
        
        public int getUserId() {
            return userId;
        }
        
        public Instant getExpiry() {
            return expiry;
        }
    }
}