package server;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;

/**
 * Stores conversation context for a chat room and handles AI interactions
 */
public class RoomContext {
    private final int roomId;
    private final String roomName;
    private final List<ChatMessage> messages = new ArrayList<>();
    private static final int MAX_CONTEXT_MESSAGES = 100;
    private static final String OLLAMA_API_URL = "http://localhost:11434/api/generate";
    private static final String DEFAULT_MODEL = "llama3";
    private boolean contextCollectionEnabled = true;
    
    /**
     * Represents a single message in the chat history
     */
    public static class ChatMessage {
        private final String username;
        private final String content;
        private final long timestamp;
        
        public ChatMessage(String username, String content, long timestamp) {
            this.username = username;
            this.content = content;
            this.timestamp = timestamp;
        }
        
        public String getUsername() {
            return username;
        }
        
        public String getContent() {
            return content;
        }
        
        public long getTimestamp() {
            return timestamp;
        }
        
        public String getFormattedTime() {
            LocalDateTime dateTime = LocalDateTime.ofInstant(
                Instant.ofEpochMilli(timestamp), 
                ZoneId.systemDefault()
            );
            return dateTime.format(DateTimeFormatter.ofPattern("HH:mm:ss"));
        }
        
        @Override
        public String toString() {
            return String.format("[%s] %s: %s", getFormattedTime(), username, content);
        }
    }
    
    public RoomContext(int roomId, String roomName) {
        this.roomId = roomId;
        this.roomName = roomName;
        Logger.log("Room Context", "Created context for room " + roomName + " (ID: " + roomId + ")");
    }
    
    /**
     * Add a message to the room's context
     */
    public void addMessage(String username, String content) {
        if (!contextCollectionEnabled) {
            return;
        }
        
        messages.add(new ChatMessage(username, content, System.currentTimeMillis()));
        // Trim context if needed
        if (messages.size() > MAX_CONTEXT_MESSAGES) {
            messages.remove(0);
        }
    }
    
    /**
     * Get the current chat history as a formatted string
     */
    public String getFormattedContext() {
        StringBuilder context = new StringBuilder();
        context.append("Chat history from room '").append(roomName).append("':\n\n");
        
        for (ChatMessage msg : messages) {
            context.append(msg.toString()).append("\n");
        }
        return context.toString();
    }
    
    /**
     * Get a summary of the context status
     */
    public String getContextStatus() {
        return String.format(
            "Room '%s' (ID: %d) context status:\n" +
            "- Context collection: %s\n" +
            "- Messages stored: %d (max: %d)\n" +
            "- Default AI model: %s",
            roomName, roomId,
            contextCollectionEnabled ? "ENABLED" : "DISABLED",
            messages.size(), MAX_CONTEXT_MESSAGES,
            DEFAULT_MODEL
        );
    }
    
    /**
     * Toggle context collection on/off
     * @return true if enabled, false if disabled
     */
    public boolean toggleContextCollection() {
        contextCollectionEnabled = !contextCollectionEnabled;
        Logger.log("Room Context", 
            "Context collection for room " + roomName + " " + 
            (contextCollectionEnabled ? "enabled" : "disabled"));
        return contextCollectionEnabled;
    }
    
    /**
     * Clear all stored messages from context
     */
    public void clearContext() {
        int count = messages.size();
        messages.clear();
        Logger.log("Room Context", "Cleared " + count + " messages from room " + roomName);
    }
    
    /**
     * Returns recent messages from the context (last N messages)
     */
    public List<String> getRecentMessages(int count) {
        List<String> result = new ArrayList<>();
        int startIndex = Math.max(0, messages.size() - count);
        
        for (int i = startIndex; i < messages.size(); i++) {
            result.add(messages.get(i).toString());
        }
        
        return result;
    }
    
    /**
     * Ask the AI a question about the chat context
     */
    public CompletableFuture<String> askAI(String question, String username) {
        // Use a virtual thread directly to perform the AI request
        return CompletableFuture.supplyAsync(() -> {
            try {
                // Check if context collection is enabled
                if (!contextCollectionEnabled) {
                    return "Context collection is currently disabled in this room. Enable it with /context toggle.";
                }
                
                // Check if we have any messages
                if (messages.isEmpty()) {
                    return "There are no messages in the context yet. Have a conversation first!";
                }
                
                // Format the prompt with context and question
                String chatContext = getFormattedContext();
                String prompt = chatContext + 
                    "\n\n" + username + " asked: " + question + 
                    "\n\nYou are a helpful Bot. Based only on the information in the chat history above, please answer the question. " +
                    "If the information is not in the chat history, say you don't have that information. " +
                    "Keep your answers concise and to the point.";
                
                Logger.log("AI Request", "User " + username + " asked Bot a question in room " + roomName);
                
                // Call Ollama API
                String response = callOllamaAPI(DEFAULT_MODEL, prompt);
                
                // Process and return the response
                return response;
            } catch (Exception e) {
                Logger.log("AI Error", "Error calling Ollama API: " + e.getMessage());
                return "Sorry, I encountered an error while processing your request: " + e.getMessage();
            }
        }, Executors.newVirtualThreadPerTaskExecutor());
    }
    
    /**
     * Call the Ollama API with the given model and prompt
     */
    private String callOllamaAPI(String model, String prompt) throws IOException {
        // Create the request JSON
        String requestBody = String.format(
            "{\"model\": \"%s\", \"prompt\": \"%s\", \"stream\": false}",
            model,
            // Escape JSON special characters
            prompt.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")
        );
        
        // Set up the HTTP connection
        URL url = new URL(OLLAMA_API_URL);
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setRequestMethod("POST");
        connection.setRequestProperty("Content-Type", "application/json");
        connection.setDoOutput(true);
        
        // Send the request
        try (OutputStream os = connection.getOutputStream()) {
            byte[] input = requestBody.getBytes("utf-8");
            os.write(input, 0, input.length);
        }
        
        // Read the response
        StringBuilder response = new StringBuilder();
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(connection.getInputStream(), "utf-8"))) {
            String responseLine;
            while ((responseLine = br.readLine()) != null) {
                response.append(responseLine.trim());
            }
        }
        
        // Extract the response text from the JSON
        String jsonResponse = response.toString();
        
        // More robust response parsing
        if (jsonResponse.contains("\"response\":")) {
            try {
                // Get the part between "response":"..." up to the next quote-comma sequence
                int startIdx = jsonResponse.indexOf("\"response\":") + 11; // length of "response":"
                int endIdx = -1;
                
                // Start at the beginning of the value after "response":
                // Look for the ending quote followed by a comma or end bracket
                boolean inQuote = false;
                boolean escaped = false;
                int searchIdx = startIdx;
                
                // Skip the opening quote
                if (jsonResponse.charAt(searchIdx) == '"') {
                    searchIdx++;
                }
                
                while (searchIdx < jsonResponse.length()) {
                    char c = jsonResponse.charAt(searchIdx);
                    
                    if (c == '\\' && !escaped) {
                        escaped = true;
                    } else if (c == '"' && !escaped) {
                        // Found the closing quote
                        endIdx = searchIdx;
                        break;
                    } else {
                        escaped = false;
                    }
                    searchIdx++;
                }
                
                if (endIdx > startIdx) {
                    return jsonResponse.substring(startIdx, endIdx);
                }
            } catch (Exception e) {
                Logger.log("AI Response Parse Error", "Failed to parse AI response: " + e.getMessage());
            }
            
            // Fallback to simpler parsing if the more robust approach fails
            try {
                String responseText = jsonResponse.split("\"response\":\"")[1];
                responseText = responseText.split("\",")[0];
                return responseText;
            } catch (Exception e) {
                Logger.log("AI Response Parse Error", "Failed to parse AI response with fallback: " + e.getMessage());
            }
        }
        
        return "Error processing AI response.";
    }
}