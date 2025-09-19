package server;

import java.util.HashSet;
import java.util.Set;

public class Room {
    private int id;
    private String name;
    private Set<User> users;
    private RoomContext context;
    private boolean aiEnabled;

    public Room(int id, String name) {
        this(id, name, false);
    }
    
    public Room(int id, String name, boolean aiEnabled) {
        this.id = id;
        this.name = name;
        this.users = new HashSet<>();
        this.aiEnabled = aiEnabled;
        // Only create context if AI is enabled
        if (aiEnabled) {
            this.context = new RoomContext(id, name);
        }
    }

    public int getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public Set<User> getUsers() {
        return users;
    }

    public void addUser(User user) {
        users.add(user);
    }

    public void removeUser(User user) {
        users.remove(user);
    }
    
    /**
     * Check if this room has AI features enabled
     */
    public boolean isAiEnabled() {
        return aiEnabled;
    }
    
    /**
     * Get the room's conversation context
     */
    public RoomContext getContext() {
        if (!aiEnabled) {
            return null;
        }
        return context;
    }
    
    /**
     * Add a message to the room's context
     */
    public void addMessageToContext(String username, String message) {
        // Only store messages if AI is enabled
        if (aiEnabled && context != null) {
            context.addMessage(username, message);
        }
    }
}
