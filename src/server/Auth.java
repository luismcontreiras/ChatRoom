package server;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Type;
import java.util.List;
import java.util.ArrayList;
import java.util.Optional;

public class Auth {
    private static final String DATABASE_PATH = "users.json";
    private static final Gson gson = new Gson();
    private static final TokenManager tokenManager = TokenManager.getInstance();

    // Load users from JSON file
    private static List<User> loadUsers() {
        File file = new File(DATABASE_PATH);
        if (!file.exists()) {
            return new ArrayList<>();
        }
        try (FileReader reader = new FileReader(file)) {
            Type listType = new TypeToken<List<User>>(){}.getType();
            List<User> users = gson.fromJson(reader, listType);
            return users != null ? users : new ArrayList<>();
        } catch (IOException e) {
            e.printStackTrace();
            return new ArrayList<>();
        }
    }

    // Save users to JSON file
    private static void saveUsers(List<User> users) {
        try (FileWriter writer = new FileWriter(DATABASE_PATH)) {
            gson.toJson(users, writer);
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    // Check if a username is already taken
    public static boolean isUsernameTaken(String username) {
        List<User> users = loadUsers();
        return users.stream().anyMatch(user -> user.getUsername().equals(username));
    }

    // Create a new user account
    public static AuthResponse createAccount(String username, String password) {
        List<User> users = loadUsers();
        
        // Check if username already exists
        if (isUsernameTaken(username)) {
            return new AuthResponse(AuthResult.USERNAME_TAKEN, null, null);
        }
        
        // Create new user with secure password
        int newId = users.size() + 1;
        String securePassword = PasswordHasher.createPasswordHash(password);
        User newUser = new User(newId, username, securePassword);
        users.add(newUser);
        saveUsers(users);
        
        // Generate a session token for the new user
        String token = tokenManager.generateToken(newUser);
        
        Logger.log("User Registration", "Registered new user with ID " + newId + ": " + username);
        return new AuthResponse(AuthResult.REGISTERED, newUser, token);
    }

    // Login with existing credentials
    public static AuthResponse login(String username, String password) {
        List<User> users = loadUsers();
        
        // Migrate legacy passwords if needed
        boolean needsSaving = false;
        for (User user : users) {
            if (!user.getPassword().contains("$")) {
                // This user still has a legacy password format - migrate it
                String securePassword = PasswordHasher.migrateLegacyPassword(user.getPassword());
                user.setPassword(securePassword);
                needsSaving = true;
                Logger.log("Password Migration", "Migrated user " + user.getUsername() + " to secure password storage");
            }
        }
        
        if (needsSaving) {
            saveUsers(users);
        }
        
        // Find user and verify password
        for (User user : users) {
            if (user.getUsername().equals(username)) {
                // Verify the password
                if (PasswordHasher.verifyPassword(password, user.getPassword())) {
                    // Generate a session token for the authenticated user
                    String token = tokenManager.generateToken(user);
                    return new AuthResponse(AuthResult.LOGGED_IN, user, token);
                } else {
                    return new AuthResponse(AuthResult.WRONG_PASSWORD, null, null);
                }
            }
        }
        
        // User not found
        return new AuthResponse(AuthResult.USER_NOT_FOUND, null, null);
    }
    
    // Login with session token
    public static AuthResponse loginWithToken(String token) {
        int userId = tokenManager.validateToken(token);
        if (userId == -1) {
            return new AuthResponse(AuthResult.INVALID_TOKEN, null, null);
        }
        
        // Find user by ID
        List<User> users = loadUsers();
        Optional<User> user = users.stream()
            .filter(u -> u.getId() == userId)
            .findFirst();
            
        if (user.isPresent()) {
            return new AuthResponse(AuthResult.LOGGED_IN, user.get(), token);
        } else {
            // User in token not found (shouldn't happen normally)
            tokenManager.invalidateToken(token);
            return new AuthResponse(AuthResult.USER_NOT_FOUND, null, null);
        }
    }
    
    // Logout (invalidate token)
    public static void logout(String token) {
        tokenManager.invalidateToken(token);
    }
    
    // Backwards compatibility with old code
    public static AuthResponse authenticate(String username, String password) {
        AuthResponse response = login(username, password);
        
        // If user not found in login, automatically create an account (old behavior)
        if (response.getResult() == AuthResult.USER_NOT_FOUND) {
            return createAccount(username, password);
        }
        
        return response;
    }

    public enum AuthResult {
        REGISTERED,
        WRONG_PASSWORD,
        LOGGED_IN,
        USER_NOT_FOUND,
        USERNAME_TAKEN,
        INVALID_TOKEN
    }
    
    public static class AuthResponse {
        private final AuthResult result;
        private final User user;
        private final String token;
        
        public AuthResponse(AuthResult result, User user, String token) {
            this.result = result;
            this.user = user;
            this.token = token;
        }
        
        public AuthResult getResult() {
            return result;
        }
        
        public User getUser() {
            return user;
        }
        
        public String getToken() {
            return token;
        }
    }
}
