package thread;

import java.util.HashSet;
import java.util.LinkedList;
import java.util.Set;
import model.OverstayAlert;

/**
 * Thread-safe bounded buffer for producer-consumer overstay alert coordination.
 * Uses synchronized methods, guarded while loops, wait(), and notifyAll().
 */
public class AlertQueue {

    private final LinkedList<OverstayAlert> queue;
    private final Set<String> enqueuedTicketIds;
    private final int capacity;
    private boolean shutdownRequested;

    public AlertQueue(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("AlertQueue capacity must be positive.");
        }
        this.queue = new LinkedList<>();
        this.enqueuedTicketIds = new HashSet<>();
        this.capacity = capacity;
        this.shutdownRequested = false;
    }

    /**
     * Producer method: waits while the queue is full and notifies waiting consumers.
     * Prevents duplicate queueing of the same active ticket ID.
     */
    public synchronized boolean enqueue(OverstayAlert alert) throws InterruptedException {
        if (alert == null || shutdownRequested) {
            return false;
        }
        if (enqueuedTicketIds.contains(alert.getTicketId())) {
            return false;
        }
        while (queue.size() >= capacity && !shutdownRequested) {
            wait();
        }
        if (shutdownRequested) {
            return false;
        }
        queue.addLast(alert);
        enqueuedTicketIds.add(alert.getTicketId());
        notifyAll();
        return true;
    }

    /**
     * Consumer method: waits while the queue is empty unless shutdown has been requested.
     */
    public synchronized OverstayAlert dequeue() throws InterruptedException {
        while (queue.isEmpty() && !shutdownRequested) {
            wait();
        }
        if (queue.isEmpty() && shutdownRequested) {
            return null;
        }
        OverstayAlert alert = queue.removeFirst();
        notifyAll();
        return alert;
    }

    /**
     * Signals shutdown and wakes all threads waiting on wait().
     */
    public synchronized void requestShutdown() {
        this.shutdownRequested = true;
        notifyAll();
    }

    public synchronized boolean isShutdownRequested() {
        return shutdownRequested;
    }

    public synchronized int size() {
        return queue.size();
    }

    public synchronized boolean hasTrackedTicket(String ticketId) {
        return enqueuedTicketIds.contains(ticketId);
    }
}
