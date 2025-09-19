package server;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Manages thread pools for the application with better naming and configuration.
 */
public class ThreadPoolManager {
    private static final ThreadPoolManager instance = new ThreadPoolManager();
    
    // Thread pool for handling client connections (using virtual threads)
    private final ExecutorService clientThreadPool;
    
    // Thread pool for background tasks (keeping platform threads for CPU-bound tasks)
    private final ScheduledExecutorService scheduledPool;
    
    private ThreadPoolManager() {
        // Create virtual thread executor for I/O-bound client connections
        clientThreadPool = Executors.newVirtualThreadPerTaskExecutor();
        
        // Create scheduled task thread pool with custom thread factory
        // Keep platform threads for CPU-bound scheduled tasks
        scheduledPool = Executors.newScheduledThreadPool(
                2,
                new CustomThreadFactory("Scheduler")
        );
        
        Logger.log("Thread Pool Manager", 
                "Initialized with virtual thread client pool, " + 
                "scheduled pool size: 2");
    }
    
    public static ThreadPoolManager getInstance() {
        return instance;
    }
    
    public ExecutorService getClientThreadPool() {
        return clientThreadPool;
    }
    
    public ScheduledExecutorService getScheduledPool() {
        return scheduledPool;
    }
    
    /**
     * Shuts down all thread pools gracefully
     */
    public void shutdown() {
        Logger.log("Thread Pool Manager", "Shutting down thread pools");
        
        // Shutdown client thread pool
        clientThreadPool.shutdown();
        try {
            if (!clientThreadPool.awaitTermination(5, TimeUnit.SECONDS)) {
                Logger.log("Thread Pool Manager", "Forcing client thread pool shutdown");
                clientThreadPool.shutdownNow();
            }
        } catch (InterruptedException e) {
            Logger.log("Thread Pool Manager", "Client thread pool shutdown interrupted");
            clientThreadPool.shutdownNow();
            Thread.currentThread().interrupt();
        }
        
        // Shutdown scheduled thread pool
        scheduledPool.shutdown();
        try {
            if (!scheduledPool.awaitTermination(5, TimeUnit.SECONDS)) {
                Logger.log("Thread Pool Manager", "Forcing scheduled thread pool shutdown");
                scheduledPool.shutdownNow();
            }
        } catch (InterruptedException e) {
            Logger.log("Thread Pool Manager", "Scheduled thread pool shutdown interrupted");
            scheduledPool.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
    
    /**
     * Custom thread factory that creates named threads for better debugging
     */
    private static class CustomThreadFactory implements ThreadFactory {
        private final String namePrefix;
        private final AtomicInteger threadNumber = new AtomicInteger(1);
        
        CustomThreadFactory(String namePrefix) {
            this.namePrefix = namePrefix;
        }
        
        @Override
        public Thread newThread(Runnable r) {
            Thread t = new Thread(r, namePrefix + "-" + threadNumber.getAndIncrement());
            if (t.isDaemon()) {
                t.setDaemon(false); // Make them non-daemon threads
            }
            if (t.getPriority() != Thread.NORM_PRIORITY) {
                t.setPriority(Thread.NORM_PRIORITY);
            }
            return t;
        }
    }
}
