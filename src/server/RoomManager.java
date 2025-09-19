package server;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

public class RoomManager {
    private static final RoomManager instance = new RoomManager();
    private final List<Room> rooms = new ArrayList<>();
    private final ReadWriteLock roomsLock = new ReentrantReadWriteLock();
    
    private RoomManager() {
        // Initialize with default rooms (AI disabled)
        createRoom("General", false);
        createRoom("Random", false);
        createRoom("Tech Support", false);
    }
    
    public static RoomManager getInstance() {
        return instance;
    }
    
    public Room createRoom(String name) {
        return createRoom(name, false);
    }
    
    public Room createRoom(String name, boolean aiEnabled) {
        roomsLock.writeLock().lock();
        try {
            int newId = rooms.size() + 1;
            Room newRoom = new Room(newId, name, aiEnabled);
            rooms.add(newRoom);
            Logger.log("Room Created", "New room created: " + name + " (ID: " + newId + ", AI: " + (aiEnabled ? "enabled" : "disabled") + ")");
            return newRoom;
        } finally {
            roomsLock.writeLock().unlock();
        }
    }
    
    public List<Room> getAllRooms() {
        roomsLock.readLock().lock();
        try {
            return new ArrayList<>(rooms);
        } finally {
            roomsLock.readLock().unlock();
        }
    }
    
    public Optional<Room> getRoomById(int id) {
        roomsLock.readLock().lock();
        try {
            return rooms.stream()
                    .filter(room -> room.getId() == id)
                    .findFirst();
        } finally {
            roomsLock.readLock().unlock();
        }
    }
    
    public void addUserToRoom(User user, int roomId) {
        roomsLock.readLock().lock();
        try {
            Optional<Room> roomOpt = getRoomById(roomId);
            if (roomOpt.isPresent()) {
                Room room = roomOpt.get();
                room.addUser(user);
                Logger.log("User Joined Room", user.getUsername() + " joined room: " + room.getName());
            }
        } finally {
            roomsLock.readLock().unlock();
        }
    }
    
    public void removeUserFromAllRooms(User user) {
        roomsLock.readLock().lock();
        try {
            for (Room room : rooms) {
                room.removeUser(user);
            }
        } finally {
            roomsLock.readLock().unlock();
        }
    }
}
