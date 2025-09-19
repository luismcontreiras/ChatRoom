import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.util.Properties;

/**
 * Manages the user's session token for persistent login
 */
public class SessionManager {
    private static final String SESSION_FILE = "session.properties";
    private Properties sessionProperties;
    
    public SessionManager() {
        sessionProperties = new Properties();
        loadSession();
    }
    
    /**
     * Saves the session token and room information
     * @param username The user's username
     * @param token The session token from server
     * @param roomId The room ID the user was in
     * @return true if saved successfully
     */
    public boolean saveSession(String username, String token, int roomId) {
        if (username == null || token == null) {
            System.err.println("Cannot save session: username or token is null");
            return false;
        }
        
        sessionProperties.setProperty("username", username);
        sessionProperties.setProperty("token", token);
        sessionProperties.setProperty("roomId", String.valueOf(roomId));
        
        try (FileWriter writer = new FileWriter(SESSION_FILE)) {
            sessionProperties.store(writer, "User Session Data");
            return true;
        } catch (IOException e) {
            System.err.println("Failed to save session: " + e.getMessage());
            return false;
        }
    }
    
    /**
     * Loads the session information from file
     * @return true if session file exists and was loaded
     */
    public boolean loadSession() {
        File sessionFile = new File(SESSION_FILE);
        if (!sessionFile.exists()) {
            return false;
        }
        
        try (FileReader reader = new FileReader(sessionFile)) {
            sessionProperties.load(reader);
            return true;
        } catch (IOException e) {
            System.err.println("Failed to load session: " + e.getMessage());
            return false;
        }
    }
    
    /**
     * Clears the session data (logout)
     * @return true if cleared successfully
     */
    public boolean clearSession() {
        File sessionFile = new File(SESSION_FILE);
        if (sessionFile.exists() && !sessionFile.delete()) {
            return false;
        }
        
        sessionProperties.clear();
        return true;
    }
    
    /**
     * Check if a valid session exists
     * @return true if session token exists
     */
    public boolean hasValidSession() {
        return sessionProperties.containsKey("token") && 
               sessionProperties.getProperty("token") != null &&
               !sessionProperties.getProperty("token").isEmpty();
    }
    
    /**
     * Get the saved session token
     * @return the session token or null if none exists
     */
    public String getToken() {
        return sessionProperties.getProperty("token");
    }
    
    /**
     * Get the saved username
     * @return the username or null if none exists
     */
    public String getUsername() {
        return sessionProperties.getProperty("username");
    }
    
    /**
     * Get the saved room ID
     * @return the room ID or -1 if none exists
     */
    public int getRoomId() {
        try {
            return Integer.parseInt(sessionProperties.getProperty("roomId", "-1"));
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}