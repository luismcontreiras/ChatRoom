import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLServerSocketFactory;
import javax.net.ssl.SSLServerSocket;
import java.io.FileInputStream;
import java.security.KeyStore;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;

import server.Logger;
import server.Auth;
import server.User;
import server.Room;
import server.RoomManager;
import server.Auth.AuthResponse;
import server.Auth.AuthResult;
import server.RoomContext;
import server.TokenManager;
import server.ThreadPoolManager;

public class Server {
    // Use thread-safe collections 
    private final CopyOnWriteArrayList<ClientConnection> clients = new CopyOnWriteArrayList<>();
    // Use concurrent map for better thread safety
    private final ConcurrentHashMap<User, Integer> userRoomMap = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, String> activeSessionTokens = new ConcurrentHashMap<>();
    // Use thread pool manager instead of creating pools directly
    private final ThreadPoolManager threadPoolManager = ThreadPoolManager.getInstance();
    // room manager
    private final RoomManager roomManager = RoomManager.getInstance();
    // token manager
    private final TokenManager tokenManager = TokenManager.getInstance();
    // token refresh interval in minutes
    private static final int TOKEN_REFRESH_INTERVAL_MINUTES = 30;

    private static class ClientConnection {
        final PrintWriter writer;
        final Socket socket;
        User user;
        int currentRoomId;
        String sessionToken;

        ClientConnection(PrintWriter writer, Socket socket) {
            this.writer = writer;
            this.socket = socket;
        }
    }

    public static void main(String[] args) {
        // Check if the port number is provided
        if (args.length < 1){
            System.out.println("Usage: java Server <port>");
            return;   
        }

        int port = Integer.parseInt(args[0]);

        new Server().start(port);
    }

    public void start(int port) {
        try {
            // Set up the key store with our server certificate
            String keyStorePath = "../server.keystore";
            String keyStorePassword = "password"; // Need to remove this part before commit!
            
            // Initialize the SSL context
            SSLContext sslContext = SSLContext.getInstance("TLS");
            KeyStore keyStore = KeyStore.getInstance("JKS");
            keyStore.load(new FileInputStream(keyStorePath), keyStorePassword.toCharArray());
            
            KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            kmf.init(keyStore, keyStorePassword.toCharArray());
            
            sslContext.init(kmf.getKeyManagers(), null, null);
            
            // Create the SSL server socket
            SSLServerSocketFactory ssf = sslContext.getServerSocketFactory();
            SSLServerSocket serverSocket = (SSLServerSocket) ssf.createServerSocket(port);
            
            // Require client authentication if you want mutual TLS
            // serverSocket.setNeedClientAuth(true);
            
            Logger.log("Server Started", "Secure server listening on port " + port);
            Logger.log("Thread Pool", "Client handler thread pool initialized");
            
            // Start the token refresh scheduler with the managed scheduled executor
            startTokenRefreshScheduler();

            while (true) {
                Socket clientSocket = serverSocket.accept();

                Logger.log("Client Connected", "New secure client connected: " + clientSocket.getInetAddress());

                // Use thread pool from manager
                threadPoolManager.getClientThreadPool().submit(() -> handleClient(clientSocket));
            }
        } catch (Exception e) {
            Logger.log("Server Exception", e.getMessage());
            e.printStackTrace();
        } finally {
            // Use manager for clean shutdown
            threadPoolManager.shutdown();
        }
    }

    // Start the token refresh scheduler using the manager's scheduled executor
    private void startTokenRefreshScheduler() {
        threadPoolManager.getScheduledPool().scheduleAtFixedRate(() -> {
            try {
                refreshActiveTokens();
            } catch (Exception e) {
                Logger.log("Token Refresh Error", "Error refreshing tokens: " + e.getMessage());
            }
        }, TOKEN_REFRESH_INTERVAL_MINUTES, TOKEN_REFRESH_INTERVAL_MINUTES, TimeUnit.MINUTES);
        
        Logger.log("Token Scheduler", "Started token refresh scheduler (interval: " + 
                  TOKEN_REFRESH_INTERVAL_MINUTES + " minutes)");
    }
    
    // Refresh all active session tokens - no lock needed with ConcurrentHashMap
    private void refreshActiveTokens() {
        // Count active and refreshed tokens
        int activeCount = 0;
        int refreshedCount = 0;
        
        // Refresh token for each active client
        for (ClientConnection client : clients) {
            if (client.user != null && client.sessionToken != null) {
                activeCount++;
                if (tokenManager.refreshToken(client.sessionToken)) {
                    refreshedCount++;
                    
                    // Send the refreshed token to the client
                    client.writer.println("SESSION_TOKEN:" + client.sessionToken);
                    
                    // Update active session map
                    activeSessionTokens.put(client.user.getUsername(), client.sessionToken);
                }
            }
        }
        
        if (refreshedCount > 0) {
            Logger.log("Token Refresh", "Refreshed " + refreshedCount + 
                      " tokens out of " + activeCount + " active sessions");
        }
    }

    private void handleClient(Socket clientSocket) {
        try (
            BufferedReader reader = new BufferedReader(new InputStreamReader(clientSocket.getInputStream()));
            PrintWriter writer = new PrintWriter(clientSocket.getOutputStream(), true)
        ) {
            User user = null;
            String authError = null;
            String sessionToken = null;
            
            // First, check if the client has a session token
            writer.println("TOKEN_CHECK");
            String tokenResponse = reader.readLine();
            
            if (tokenResponse != null && tokenResponse.startsWith("TOKEN:")) {
                sessionToken = tokenResponse.substring(6); // Remove "TOKEN:" prefix
                Auth.AuthResponse authResponse = Auth.loginWithToken(sessionToken);
                
                if (authResponse.getResult() == Auth.AuthResult.LOGGED_IN) {
                    user = authResponse.getUser();
                    Logger.log("Token Authentication", "User " + user.getUsername() + " authenticated with token");
                    writer.println("TOKEN_VALID:" + user.getUsername());
                    
                    // After token login, client might send room ID to rejoin
                    String nextLine = reader.readLine();
                    int roomId = 1; // Default to room 1
                    
                    if (nextLine != null && nextLine.startsWith("ROOM_ID:")) {
                        try {
                            roomId = Integer.parseInt(nextLine.substring(8));
                            // Store this value to use after room selection
                            userRoomMap.put(user, roomId);
                        } catch (NumberFormatException e) {
                            // Invalid room ID format, ignore
                        }
                    }
                    
                    // Add client connection to clients list
                    ClientConnection clientConnection = new ClientConnection(writer, clientSocket);
                    clientConnection.user = user;
                    clientConnection.sessionToken = sessionToken;
                    
                    clients.add(clientConnection);
                    // Add to active sessions map
                    activeSessionTokens.put(user.getUsername(), sessionToken);
                    
                    // Try to join the saved room
                    Optional<Room> roomOpt = roomManager.getRoomById(roomId);
                    if (roomOpt.isPresent()) {
                        Room room = roomOpt.get();
                        roomManager.addUserToRoom(user, roomId);
                        clientConnection.currentRoomId = roomId;
                        writer.println("Rejoined previous room: " + room.getName());
                        writer.println("ROOM_ID:" + roomId);
                        String timestamp = getTimestampString();
                        broadcastToRoom(clientConnection.currentRoomId, 
                            timestamp + " " + user.getUsername() + " has joined the room", null);
                        
                        // Continue to main message handling loop
                        handleMessages(clientConnection, reader);
                        return;
                    } else {
                        writer.println("Saved room not found. Joined General room.");
                        roomManager.addUserToRoom(user, 1);
                        clientConnection.currentRoomId = 1;
                        String timestamp = getTimestampString();
                        broadcastToRoom(1, timestamp + " " + user.getUsername() + " has joined the room", null);
                    }
                    
                    // Continue to main message handling loop
                    handleMessages(clientConnection, reader);
                    return;
                } else {
                    // Token is invalid, fall back to normal authentication
                    writer.println("TOKEN_INVALID");
                    Logger.log("Token Authentication", "Invalid token provided, falling back to regular auth");
                    
                    // Clear any room mappings that might be associated with this token
                    // to prevent auto-joining after a credential login
                    if (user != null) {
                        userRoomMap.remove(user);
                    }
                }
            }
            
            // Standard username/password authentication
            while (user == null) {
                if (authError != null) {
                    writer.println(authError);
                } else {
                    writer.println("Welcome to the chat server!");
                }
                writer.println("1. Login");
                writer.println("2. Create a new account");
                writer.println("Enter your choice (1-2):");
                String choice = reader.readLine();
                if (choice == null) return;
                if ("2".equals(choice)) {
                    // Account creation process
                    writer.println("=== Create a new account ===");
                    writer.println("Enter username:");
                    String username = reader.readLine();
                    if (username == null) return;
                    writer.println("Enter password:");
                    String password = reader.readLine();
                    if (password == null) return;
                    Auth.AuthResponse authResponse = Auth.createAccount(username, password);
                    switch (authResponse.getResult()) {
                        case REGISTERED:
                            writer.println("Account created successfully! You are now logged in.");
                            user = authResponse.getUser();
                            // Send the session token to the client
                            sessionToken = authResponse.getToken();
                            writer.println("SESSION_TOKEN:" + sessionToken);
                            authError = null;
                            break;
                        case USERNAME_TAKEN:
                            authError = "Username already taken.";
                            break;
                        default:
                            authError = "An error occurred during registration.";
                            break;
                    }
                } else if ("1".equals(choice)) {
                    // Login process
                    writer.println("=== Login ===");
                    writer.println("Enter username:");
                    String username = reader.readLine();
                    if (username == null) return;
                    writer.println("Enter password:");
                    String password = reader.readLine();
                    if (password == null) return;
                    
                    // Check if this is a token authentication attempt
                    if (password.startsWith("TOKEN:")) {
                        // Extract token and authenticate with it
                        sessionToken = password.substring(6);
                        Auth.AuthResponse authResponse = Auth.loginWithToken(sessionToken);
                        
                        if (authResponse.getResult() == Auth.AuthResult.LOGGED_IN) {
                            writer.println("Login successful!");
                            user = authResponse.getUser();
                            // Send the session token to the client (same token)
                            writer.println("SESSION_TOKEN:" + sessionToken);
                            authError = null;
                            
                            // After token login, client might send room ID to rejoin
                            String nextLine = reader.readLine();
                            int savedRoomId = -1;
                            
                            if (nextLine != null && nextLine.startsWith("ROOM_ID:")) {
                                try {
                                    savedRoomId = Integer.parseInt(nextLine.substring(8));
                                    // Store this value to use after room selection
                                    userRoomMap.put(user, savedRoomId);
                                } catch (NumberFormatException e) {
                                    // Invalid room ID format, ignore
                                }
                            }
                        } else {
                            authError = "Invalid token or session expired.";
                        }
                    } else {
                        // Normal password authentication
                        Auth.AuthResponse authResponse = Auth.login(username, password);
                        switch (authResponse.getResult()) {
                            case LOGGED_IN:
                                writer.println("Login successful!");
                                user = authResponse.getUser();
                                // Send the session token to the client
                                sessionToken = authResponse.getToken();
                                writer.println("SESSION_TOKEN:" + sessionToken);
                                authError = null;
                                break;
                            case WRONG_PASSWORD:
                            case USER_NOT_FOUND:
                                authError = "Wrong credentials.";
                                break;
                            default:
                                authError = "An error occurred during login.";
                                break;
                        }
                    }
                } else {
                    writer.println("Invalid choice. Please enter 1 or 2.");
                }
            }
            
            // At this point, user is authenticated, create client connection
            ClientConnection clientConnection = new ClientConnection(writer, clientSocket);
            clientConnection.user = user;
            clientConnection.sessionToken = sessionToken;
            
            clients.add(clientConnection);
            // Add to active sessions map
            if (sessionToken != null) {
                activeSessionTokens.put(user.getUsername(), sessionToken);
            }
            
            // Check if user has a saved room from token login
            Integer savedRoomId = userRoomMap.get(user);
            if (savedRoomId != null && savedRoomId > 0) {
                userRoomMap.remove(user); // Remove to avoid reuse
                
                // Try to join the saved room
                Optional<Room> roomOpt = roomManager.getRoomById(savedRoomId);
                if (roomOpt.isPresent()) {
                    Room room = roomOpt.get();
                    roomManager.addUserToRoom(user, savedRoomId);
                    clientConnection.currentRoomId = savedRoomId;
                    writer.println("Rejoined previous room: " + room.getName());
                    writer.println("ROOM_ID:" + savedRoomId);
                    String timestamp = getTimestampString();
                    broadcastToRoom(clientConnection.currentRoomId, 
                        timestamp + " " + user.getUsername() + " has joined the room", null);
                    
                    // Skip room selection and go directly to handling messages
                    handleMessages(clientConnection, reader);
                    return;
                }
            }
            
            // Show available rooms and let user select
            showRoomSelection(clientConnection);
            
            // If no saved room or room doesn't exist anymore, proceed with normal room selection
            String roomChoice = reader.readLine();
            int roomId;
            try {
                roomId = Integer.parseInt(roomChoice);
                Optional<Room> roomOpt = roomManager.getRoomById(roomId);
                if (roomOpt.isPresent()) {
                    Room room = roomOpt.get();
                    roomManager.addUserToRoom(user, roomId);
                    clientConnection.currentRoomId = roomId;
                    writer.println("You have joined room: " + room.getName());
                    // Send room ID to client for session saving
                    writer.println("ROOM_ID:" + roomId);
                    String timestamp = getTimestampString();
                    broadcastToRoom(clientConnection.currentRoomId, 
                        timestamp + " " + user.getUsername() + " has joined the room", null);
                } else {
                    writer.println("Invalid room selection. Joined General room.");
                    roomManager.addUserToRoom(user, 1);
                    clientConnection.currentRoomId = 1;
                    // Send room ID to client for session saving
                    writer.println("ROOM_ID:1");
                    String timestamp = getTimestampString();
                    broadcastToRoom(1, timestamp + " " + user.getUsername() + " has joined the room", null);
                }
            } catch (NumberFormatException e) {
                writer.println("Invalid selection. Joined General room.");
                roomManager.addUserToRoom(user, 1);
                clientConnection.currentRoomId = 1;
                // Send room ID to client for session saving
                writer.println("ROOM_ID:1");
                String timestamp = getTimestampString();
                broadcastToRoom(1, timestamp + " " + user.getUsername() + " has joined the room", null);
            }
            
            // Handle messages from the client
            handleMessages(clientConnection, reader);
            
        } catch (Exception e) {
            Logger.log("Client Error", "Error handling client: " + e.getMessage());
            e.printStackTrace();
        }
    }
    
    private void handleMessages(ClientConnection clientConnection, BufferedReader reader) throws IOException {
        // Process messages from the client
        String message;
        while ((message = reader.readLine()) != null) {
            if (message.startsWith("/")) {
                // Command processing
                if (message.startsWith("/join ")) {
                    try {
                        int newRoomId = Integer.parseInt(message.substring(6));
                        Optional<Room> roomOpt = roomManager.getRoomById(newRoomId);
                        if (roomOpt.isPresent()) {
                            Room room = roomOpt.get();
                            // Announce leaving current room
                            String leaveTimestamp = getTimestampString();
                            broadcastToRoom(clientConnection.currentRoomId, 
                                leaveTimestamp + " " + clientConnection.user.getUsername() + " has left the room", null);
                            
                            // Update user's room
                            Room currentRoom = roomManager.getRoomById(clientConnection.currentRoomId).orElse(null);
                            if (currentRoom != null) {
                                currentRoom.removeUser(clientConnection.user);
                            }
                            roomManager.addUserToRoom(clientConnection.user, newRoomId);
                            clientConnection.currentRoomId = newRoomId;
                            
                            // Announce joining new room
                            clientConnection.writer.println("You have joined room: " + room.getName());
                            // Send room ID to client for session saving
                            clientConnection.writer.println("ROOM_ID:" + newRoomId);
                            
                            // Add timestamp to the joining message
                            String timestamp = getTimestampString();
                            broadcastToRoom(clientConnection.currentRoomId, 
                                timestamp + " " + clientConnection.user.getUsername() + " has joined the room", null);
                            
                            // Refresh the token on room change
                            refreshClientToken(clientConnection);
                        } else {
                            clientConnection.writer.println("Room not found.");
                        }
                    } catch (NumberFormatException e) {
                        clientConnection.writer.println("Invalid room ID. Use /rooms to see available rooms.");
                    }
                } else if (message.equals("/rooms")) {
                    showAvailableRooms(clientConnection);
                } else if (message.startsWith("/create ")) {
                    String roomName = message.substring(8).trim();
                    if (!roomName.isEmpty()) {
                        // Ask if this should be an AI-enabled room
                        clientConnection.writer.println("AI room? (yes/no)");
                        
                        try {
                            // Wait for user's response
                            String aiChoice = reader.readLine();
                            boolean enableAi = "yes".equalsIgnoreCase(aiChoice);
                            
                            // Create the room with AI enabled/disabled as chosen
                            Room newRoom = roomManager.createRoom(roomName, enableAi);
                            int newRoomId = newRoom.getId();
                            
                            String aiStatus = enableAi ? " (AI enabled)" : "";
                            clientConnection.writer.println("Created room: " + roomName + aiStatus + " (ID: " + newRoomId + ")");
                        } catch (IOException e) {
                            // If there's an error reading the response, create a non-AI room
                            Room newRoom = roomManager.createRoom(roomName, false);
                            int newRoomId = newRoom.getId();
                            clientConnection.writer.println("Created room: " + roomName + " (ID: " + newRoomId + ")");
                        }
                    } else {
                        clientConnection.writer.println("Room name cannot be empty.");
                    }
                } else if (message.equals("/logout")) {
                    // Handle logout - invalidate the token
                    if (clientConnection.sessionToken != null) {
                        // Remove from active sessions map
                        clients.remove(clientConnection);
                        activeSessionTokens.remove(clientConnection.user.getUsername());
                        
                        // Invalidate the token in the token manager
                        Auth.logout(clientConnection.sessionToken);
                        clientConnection.sessionToken = null;
                    }
                    
                    // Send logout confirmation to client
                    clientConnection.writer.println("LOGOUT");
                    // Close connection handled by finally block
                    break;
                } else if (message.startsWith("/ask ")) {
                    // Handle AI query command
                    String question = message.substring(5).trim();
                    if (question.isEmpty()) {
                        clientConnection.writer.println("Please provide a question after /ask");
                        continue;
                    }
                    
                    // Get the current room
                    Optional<Room> roomOpt = roomManager.getRoomById(clientConnection.currentRoomId);
                    if (!roomOpt.isPresent()) {
                        clientConnection.writer.println("Error: Could not find your current room.");
                        continue;
                    }
                    
                    Room room = roomOpt.get();
                    
                    // Check if AI is enabled for this room
                    if (!room.isAiEnabled()) {
                        clientConnection.writer.println("AI features are not enabled in this room. Only AI-enabled rooms can use the /ask command.");
                        continue;
                    }
                    
                    RoomContext context = room.getContext();
                    if (context == null) {
                        clientConnection.writer.println("Error: Room context not available.");
                        continue;
                    }
                    
                    // Inform user that the request is being processed
                    clientConnection.writer.println("🤖 Bot is processing your question: \"" + question + "\"");
                    
                    // Ask AI the question
                    context.askAI(question, clientConnection.user.getUsername())
                        .thenAccept(aiResponse -> {
                            // Clean the response - remove any metadata that might be included
                            String cleanedResponse = cleanAIResponse(aiResponse);
                            
                            // Replace escaped newlines with actual newlines
                            cleanedResponse = cleanedResponse.replace("\\n", "\n");
                            
                            // Format the timestamp
                            String timestamp = getTimestampString();
                            
                            // Send AI's response to the room
                            String aiMessage = timestamp + " 🤖 Bot: \"" + cleanedResponse + "\"";
                            
                            // Send to all users in the room, including the asker
                            broadcastToRoom(clientConnection.currentRoomId, aiMessage, null);
                            
                            // Add AI's response to the room context
                            room.addMessageToContext("Bot", cleanedResponse);
                            
                            // Refresh the token after AI interaction
                            refreshClientToken(clientConnection);
                        })
                        .exceptionally(ex -> {
                            // Handle any errors
                            clientConnection.writer.println("Error processing AI request: " + ex.getMessage());
                            return null;
                        });
                } else if (message.startsWith("/context")) {
                    // Handle context commands
                    String[] parts = message.split("\\s+", 3);
                    if (parts.length < 2) {
                        clientConnection.writer.println("Context commands: /context status, /context toggle, /context clear, /context recent");
                        continue;
                    }
                    
                    // Get the current room
                    Optional<Room> roomOpt = roomManager.getRoomById(clientConnection.currentRoomId);
                    if (!roomOpt.isPresent()) {
                        clientConnection.writer.println("Error: Could not find your current room.");
                        continue;
                    }
                    
                    Room room = roomOpt.get();
                    
                    // Check if AI is enabled for this room
                    if (!room.isAiEnabled()) {
                        clientConnection.writer.println("AI features are not enabled in this room. Only AI-enabled rooms can use the /context commands.");
                        continue;
                    }
                    
                    RoomContext context = room.getContext();
                    if (context == null) {
                        clientConnection.writer.println("Error: Room context not available.");
                        continue;
                    }
                    
                    String subCommand = parts[1].toLowerCase();
                    
                    switch (subCommand) {
                        case "status":
                            // Show context status
                            clientConnection.writer.println(context.getContextStatus());
                            break;
                            
                        case "toggle":
                            // Toggle context collection
                            boolean enabled = context.toggleContextCollection();
                            String statusMsg = "Context collection is now " + (enabled ? "ENABLED" : "DISABLED") + 
                                " in room '" + room.getName() + "'";
                            
                            // Notify all users in the room with timestamp
                            String timestamp = getTimestampString();
                            broadcastToRoom(clientConnection.currentRoomId, 
                                timestamp + " 🔧 " + clientConnection.user.getUsername() + " " + statusMsg, null);
                            break;
                            
                        case "clear":
                            // Clear the context
                            context.clearContext();
                            
                            // Notify all users in the room with timestamp
                            timestamp = getTimestampString();
                            broadcastToRoom(clientConnection.currentRoomId, 
                                timestamp + " 🧹 " + clientConnection.user.getUsername() + " cleared the room's conversation history", null);
                            break;
                            
                        case "recent":
                            // Show recent messages
                            int count = 10; // Default
                            if (parts.length > 2) {
                                try {
                                    count = Integer.parseInt(parts[2]);
                                } catch (NumberFormatException e) {
                                    // Use default
                                }
                            }
                            
                            List<String> recentMessages = context.getRecentMessages(count);
                            if (recentMessages.isEmpty()) {
                                clientConnection.writer.println("No messages in context.");
                            } else {
                                clientConnection.writer.println("Recent messages in context:");
                                for (String msg : recentMessages) {
                                    clientConnection.writer.println("  " + msg);
                                }
                                clientConnection.writer.println("Total messages in context: " + recentMessages.size());
                            }
                            break;
                            
                        default:
                            clientConnection.writer.println("Unknown context command. Available: status, toggle, clear, recent");
                    }
                } else {
                    clientConnection.writer.println("Unknown command. Available commands: /join, /rooms, /create, /logout, /ask, /context");
                }
            } else {
                // Regular message - broadcast to the room
                String timestamp = getTimestampString();
                broadcastToRoom(clientConnection.currentRoomId, 
                    timestamp + " " + clientConnection.user.getUsername() + ": " + message, clientConnection);
                
                // Add message to room context
                Optional<Room> roomOpt = roomManager.getRoomById(clientConnection.currentRoomId);
                if (roomOpt.isPresent()) {
                    Room room = roomOpt.get();
                    room.addMessageToContext(clientConnection.user.getUsername(), message);
                }
                
                // Refresh token occasionally when user is active
                // Refresh every 5th message (or adjust as needed)
                if (Math.random() < 0.2) {
                    refreshClientToken(clientConnection);
                }
            }
        }
        
        // Clean up when client disconnects
        clients.remove(clientConnection);
        
        // Announce user leaving the room with timestamp
        String timestamp = getTimestampString();
        broadcastToRoom(clientConnection.currentRoomId, 
            timestamp + " " + clientConnection.user.getUsername() + " has left the room", null);
        
        // Remove user from room
        Room currentRoom = roomManager.getRoomById(clientConnection.currentRoomId).orElse(null);
        if (currentRoom != null) {
            currentRoom.removeUser(clientConnection.user);
        }
        
        try {
            clientConnection.socket.close();
        } catch (IOException e) {
            // Ignore close errors
        }
    }
    
    private void showRoomSelection(ClientConnection client) {
        client.writer.println("Available rooms:");
        List<Room> rooms = roomManager.getAllRooms();
        for (Room room : rooms) {
            String aiStatus = room.isAiEnabled() ? " (AI Room)" : "";
            client.writer.println(room.getId() + ". " + room.getName() + aiStatus + " (" + room.getUsers().size() + " users)");
        }
        client.writer.println("Enter room number to join:");
    }
    
    private void showAvailableRooms(ClientConnection client) {
        client.writer.println("Available rooms:");
        List<Room> rooms = roomManager.getAllRooms();
        for (Room room : rooms) {
            String aiStatus = room.isAiEnabled() ? " (AI Room)" : "";
            client.writer.println(room.getId() + ". " + room.getName() + aiStatus + " (" + room.getUsers().size() + " users)");
        }
    }

    private void broadcastToRoom(int roomId, String message, ClientConnection sender) {
        for (ClientConnection client : clients) {
            // Skip the sender and clients not in this room
            if (client != sender && client.currentRoomId == roomId) {
                client.writer.println(message);
            }
        }
    }

    private void broadcast(String message, ClientConnection sender) {
        for (ClientConnection client : clients) {
            // Skip the sender
            if (client != sender) {
                client.writer.println(message);
            }
        }
    }
    
    /**
     * Cleans the AI response to ensure only the relevant text is shown
     * Removes any JSON metadata or debugging information
     */
    private String cleanAIResponse(String aiResponse) {
        if (aiResponse == null || aiResponse.isEmpty()) {
            return "No response generated.";
        }
        
        // If the response contains a done marker or context array, clean it
        if (aiResponse.contains(",\"done\":true") || aiResponse.contains(",\"context\":[")) {
            try {
                // Extract just the text response part before any metadata
                int doneIndex = aiResponse.indexOf(",\"done\":");
                int contextIndex = aiResponse.indexOf(",\"context\":[");
                
                int cutoffIndex = -1;
                if (doneIndex > 0) {
                    cutoffIndex = doneIndex;
                }
                if (contextIndex > 0 && (cutoffIndex == -1 || contextIndex < cutoffIndex)) {
                    cutoffIndex = contextIndex;
                }
                
                if (cutoffIndex > 0) {
                    return aiResponse.substring(0, cutoffIndex);
                }
            } catch (Exception e) {
                Logger.log("AI Response Cleaning Error", "Failed to clean AI response: " + e.getMessage());
                // Continue with the original response if parsing fails
            }
        }
        
        return aiResponse;
    }

    /**
     * Returns a formatted timestamp string for the current time
     */
    private String getTimestampString() {
        java.time.LocalTime now = java.time.LocalTime.now();
        return String.format("[%02d:%02d:%02d]", now.getHour(), now.getMinute(), now.getSecond());
    }

    /**
     * Manually refreshes the session token for a client
     * Used when performing actions that should keep the session alive
     */
    private void refreshClientToken(ClientConnection client) {
        if (client.user != null && client.sessionToken != null) {
            // Refresh the token
            if (tokenManager.refreshToken(client.sessionToken)) {
                // Send the refreshed token to the client
                client.writer.println("SESSION_TOKEN:" + client.sessionToken);
                
                // Update the active sessions map
                activeSessionTokens.put(client.user.getUsername(), client.sessionToken);
                
                Logger.log("Token Refresh", "Manually refreshed token for user: " + client.user.getUsername());
            }
        }
    }
}