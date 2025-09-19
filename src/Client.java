import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.net.Socket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.SSLSocket;
import java.io.FileInputStream;
import java.security.KeyStore;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.SSLContext;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public class Client {
    private SessionManager sessionManager;
    private String currentUsername;
    private int currentRoomId = -1;
    private boolean waitingForUsername = false;
    private boolean waitingForPassword = false;
    private boolean initialMenuShown = false;
    private boolean usingTokenLogin = false;
    private final AtomicBoolean loginSuccess = new AtomicBoolean(false);
    // Use virtual threads instead of a cached thread pool
    private final ExecutorService executorService = Executors.newVirtualThreadPerTaskExecutor();
    private PrintWriter serverWriter;
    private final AtomicBoolean isConnected = new AtomicBoolean(true);

    public static void main(String[] args) {
        if (args.length < 2) {
            System.out.println("Usage: java Client <server_address> <server_port>");
            return;
        }

        String hostname = args[0];
        int port = Integer.parseInt(args[1]);

        new Client().start(hostname, port);
    }

    public Client() {
        sessionManager = new SessionManager();
    }

    public void start(String hostname, int port) {
        try {
            // Set up the trust store with the server's certificate
            String trustStorePath = "../client.truststore";
            String trustStorePassword = "password"; // Need to remove this part before commit!
            
            // Initialize the SSL context
            SSLContext sslContext = SSLContext.getInstance("TLS");
            KeyStore trustStore = KeyStore.getInstance("JKS");
            trustStore.load(new FileInputStream(trustStorePath), trustStorePassword.toCharArray());
            
            TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            tmf.init(trustStore);
            
            sslContext.init(null, tmf.getTrustManagers(), null);
            
            // Create the SSL socket
            SSLSocketFactory ssf = sslContext.getSocketFactory();
            SSLSocket socket = (SSLSocket) ssf.createSocket(hostname, port);
            
            // Enable hostname verification
            socket.startHandshake();
            
            try (
                BufferedReader serverReader = new BufferedReader(new InputStreamReader(socket.getInputStream()));
                PrintWriter writer = new PrintWriter(socket.getOutputStream(), true);
                BufferedReader consoleReader = new BufferedReader(new InputStreamReader(System.in))
            ) {
                serverWriter = writer;
                
                // Start a thread from thread pool to continuously listen for the server messages
                executorService.submit(() -> {
                    String serverMessage;
                    try {
                        while (isConnected.get() && (serverMessage = serverReader.readLine()) != null) {
                            // Check for special protocol messages
                            if (serverMessage.equals("TOKEN_CHECK")) {
                                // Don't automatically send the token
                                // Instead, show a menu if we have a saved session
                                if (sessionManager.hasValidSession() && !initialMenuShown) {
                                    initialMenuShown = true;
                                    System.out.println("=== Welcome to the Chat Client ===");
                                    System.out.println("1. Login with saved session (" + sessionManager.getUsername() + ")");
                                    System.out.println("2. Login with credentials");
                                    System.out.println("3. Create new account");
                                    System.out.println("Enter your choice (1-3):");
                                    
                                    // Wait for the server's normal auth flow
                                    serverWriter.println("NO_TOKEN");
                                } else {
                                    // No token or menu already shown, proceed with normal auth
                                    serverWriter.println("NO_TOKEN");
                                }
                            } else if (serverMessage.startsWith("SESSION_TOKEN:")) {
                                // Save the session token
                                String token = serverMessage.substring(14);
                                // Don't use getUsername() which will be null on first login
                                if (currentUsername == null) {
                                    System.err.println("Error: Cannot save session without username");
                                } else {
                                    sessionManager.saveSession(currentUsername, token, currentRoomId > 0 ? currentRoomId : 1);
                                    // Only print session saved message on initial login, not on refresh
                                    if (!loginSuccess.get()) {
                                        System.out.println("Session saved.");
                                    }
                                }
                            } else if (serverMessage.startsWith("ROOM_ID:")) {
                                // Save the room ID
                                try {
                                    currentRoomId = Integer.parseInt(serverMessage.substring(8));
                                    if (sessionManager.hasValidSession() && currentUsername != null) {
                                        sessionManager.saveSession(currentUsername, sessionManager.getToken(), currentRoomId);
                                        System.out.println("Room ID " + currentRoomId + " saved to session.");
                                    }
                                } catch (NumberFormatException e) {
                                    // Invalid room ID
                                }
                            } else if (serverMessage.startsWith("TOKEN_VALID:")) {
                                // Token was valid, server confirmed username
                                currentUsername = serverMessage.substring(12);
                                System.out.println("Welcome back, " + currentUsername + "!");
                            } else if (serverMessage.equals("TOKEN_INVALID")) {
                                // Token was invalid, clear it
                                sessionManager.clearSession();
                                System.out.println("Previous session expired. Please login again.");
                                usingTokenLogin = false;
                                loginSuccess.set(false);
                            } else if (serverMessage.equals("LOGOUT")) {
                                // Server confirmed logout
                                sessionManager.clearSession();
                                System.out.println("Logged out successfully. Session cleared.");
                                socket.close(); // Close the connection
                                return;
                            } else if (serverMessage.equals("Enter username:")) {
                                // Server is asking for username
                                waitingForUsername = true;
                                waitingForPassword = false;
                                System.out.println(serverMessage);
                            } else if (serverMessage.equals("Enter password:")) {
                                // Server is asking for password
                                waitingForUsername = false;
                                waitingForPassword = true;
                                System.out.println(serverMessage);
                            } else if (serverMessage.equals("Invalid token or session expired.") ||
                                       serverMessage.equals("Wrong credentials.") ||
                                       serverMessage.equals("An error occurred during login.")) {
                                // Login error, make sure we're not in token login mode
                                usingTokenLogin = false;
                                loginSuccess.set(false);
                                System.out.println(serverMessage);
                            } else if (serverMessage.startsWith("Login successful!")) {
                                // Login was successful
                                waitingForUsername = false;
                                waitingForPassword = false;
                                System.out.println(serverMessage);
                                
                                // Signal login success for auto-join process
                                if (usingTokenLogin) {
                                    System.out.println("Will auto-join room " + sessionManager.getRoomId() + " after login");
                                    loginSuccess.set(true);
                                    
                                    // Start a thread to trigger room list after login
                                    triggerRoomListAfterLogin();
                                }
                            } else if (serverMessage.equals("Enter room number to join:")) {
                                // Server is asking for room choice
                                System.out.println(serverMessage);
                                
                                // If we're using token login and need to auto-join, do it now
                                if (usingTokenLogin && loginSuccess.get() && sessionManager.getRoomId() > 0) {
                                    // Send the room ID
                                    int roomId = sessionManager.getRoomId();
                                    serverWriter.println(String.valueOf(roomId));
                                    System.out.println("Auto-joining room " + roomId);
                                    loginSuccess.set(false); // Reset for next login
                                }
                            } else if (serverMessage.startsWith("Account created successfully!")) {
                                // Account creation was successful
                                waitingForUsername = false;
                                waitingForPassword = false;
                                System.out.println(serverMessage);
                            } else if (serverMessage.startsWith("Welcome to the chat server!")) {
                                // Server's welcome message - if we showed our own menu, don't show server's
                                if (!initialMenuShown) {
                                    System.out.println(serverMessage);
                                }
                            } else if (serverMessage.startsWith("1. Login") && initialMenuShown) {
                                // Don't print this - already showed our own menu
                            } else if (serverMessage.startsWith("2. Create") && initialMenuShown) {
                                // Don't print this - already showed our own menu
                            } else if (serverMessage.startsWith("Enter your choice") && initialMenuShown) {
                                // Don't print this - already showed our own menu
                            } else {
                                // Regular message from server
                                System.out.println(serverMessage);
                            }
                        }
                    } catch (IOException e) {
                        // Connection might be closed
                        System.out.println("Connection to server lost.");
                        isConnected.set(false);
                    }
                });

                // Display help info after connecting
                System.out.println("\nCommands:");
                System.out.println("/join <roomId> - Join a different room");
                System.out.println("/rooms - Show available rooms");
                System.out.println("/create <roomName> - Create a new room (you'll be asked if it should be AI-enabled)");
                System.out.println("/ask <question> - Ask Bot about the room's conversation history (only in AI-enabled rooms)");
                System.out.println("/context status - Show room context status (only in AI-enabled rooms)");
                System.out.println("/context toggle - Enable/disable context collection (only in AI-enabled rooms)");
                System.out.println("/context clear - Clear room context history (only in AI-enabled rooms)");
                System.out.println("/context recent [n] - Show recent messages in context (only in AI-enabled rooms)");
                System.out.println("/logout - Logout and clear session");

                // Main thread reads input from user and sends to server
                String userInput;
                while (isConnected.get() && (userInput = consoleReader.readLine()) != null) {
                    // Check if we're at our custom menu
                    if (initialMenuShown && (userInput.equals("1") || userInput.equals("2") || userInput.equals("3"))) {
                        if (userInput.equals("1")) {
                            // Login with saved session - this is token login
                            usingTokenLogin = true;
                            serverWriter.println("1"); // Choose login option
                            String username = sessionManager.getUsername();
                            
                            // Handle the username prompt
                            // Wait briefly for server to send "Enter username:"
                            Thread.sleep(200);
                            serverWriter.println(username);
                            currentUsername = username;
                            
                            // Wait briefly for server to send "Enter password:"
                            Thread.sleep(200);
                            // Send the password (we don't store it, so use the token as identification)
                            serverWriter.println("TOKEN:" + sessionManager.getToken());
                            
                            initialMenuShown = false;
                            continue;
                        } else if (userInput.equals("2")) {
                            // Login with credentials - do NOT auto-join room
                            usingTokenLogin = false;
                            loginSuccess.set(false);
                            serverWriter.println("1");
                            initialMenuShown = false;
                            continue;
                        } else if (userInput.equals("3")) {
                            // Create new account - do NOT auto-join room
                            usingTokenLogin = false;
                            loginSuccess.set(false);
                            serverWriter.println("2");
                            initialMenuShown = false;
                            continue;
                        }
                    } else if (userInput.equals("1") && !initialMenuShown && 
                               serverWriter != null && !usingTokenLogin) {
                        // This is selecting login from the server's menu (not our custom menu)
                        // Ensure we're not in token login mode for this path
                        usingTokenLogin = false;
                        loginSuccess.set(false);
                    }
                    
                    // If we're waiting for username, store it
                    if (waitingForUsername) {
                        currentUsername = userInput;
                    }
                    
                    // Send the input to server
                    serverWriter.println(userInput);
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            // Clean shutdown of thread pool
            isConnected.set(false);
            shutdownThreadPool();
        }
    }
    
    /**
     * Custom thread factory for client threads
     */
    private static class ClientThreadFactory implements ThreadFactory {
        private final AtomicInteger threadNumber = new AtomicInteger(1);
        
        @Override
        public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "Client-Worker-" + threadNumber.getAndIncrement());
            t.setDaemon(true); // Use daemon threads for client workers
            return t;
        }
    }
    
    /**
     * Shuts down the executor service cleanly with improved timeout handling
     */
    private void shutdownThreadPool() {
        executorService.shutdown();
        try {
            // Try a graceful shutdown first
            if (!executorService.awaitTermination(2, TimeUnit.SECONDS)) {
                System.out.println("Forcing executor service shutdown...");
                executorService.shutdownNow();
                
                // Wait a bit more forcibly
                if (!executorService.awaitTermination(2, TimeUnit.SECONDS)) {
                    System.err.println("Executor service didn't terminate");
                }
            }
        } catch (InterruptedException ie) {
            // (Re-)Cancel if current thread also interrupted
            executorService.shutdownNow();
            // Preserve interrupt status
            Thread.currentThread().interrupt();
        }
    }
    
    /**
     * Triggers the room list to display after login by sending /rooms command
     */
    private void triggerRoomListAfterLogin() {
        if (isConnected.get()) {
            executorService.submit(() -> {
                try {
                    // Wait a moment for login process to complete
                    Thread.sleep(500);
                    
                    // Send /rooms command to trigger room list display
                    serverWriter.println("/rooms");
                    
                    // Wait for room list to display
                    Thread.sleep(200);
                } catch (Exception e) {
                    System.err.println("Error during auto-join: " + e.getMessage());
                }
            });
        }
    }
}