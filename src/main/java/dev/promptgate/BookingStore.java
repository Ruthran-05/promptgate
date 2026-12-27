package dev.promptgate;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A small in-memory stand-in for a database. Every test gets a fresh store. */
public class BookingStore {
    private final Map<String, Booking> bookings = new LinkedHashMap<>();
    private int nextId = 200;

    public BookingStore(List<Booking> initialBookings) {
        for (Booking booking : initialBookings) {
            bookings.put(booking.id(), booking);
        }
    }

    public Booking create(String customerId, String roomId, String requestId) {
        String id;
        do {
            id = "B" + nextId++;
        } while (bookings.containsKey(id));
        Booking booking = new Booking(id, customerId, roomId, requestId, false);
        bookings.put(booking.id(), booking);
        return booking;
    }

    public Booking findById(String id) {
        return bookings.get(id);
    }

    public Booking findByRequest(String customerId, String requestId) {
        for (Booking booking : bookings.values()) {
            if (booking.customerId().equals(customerId)
                    && booking.requestId().equals(requestId)) {
                return booking;
            }
        }
        return null;
    }

    public void cancel(String id) {
        Booking booking = bookings.get(id);
        if (booking == null) {
            throw new IllegalArgumentException("Unknown booking: " + id);
        }
        bookings.put(id, booking.cancel());
    }

    /** Copy the state so later changes cannot affect our evidence. */
    public List<Booking> snapshot() {
        List<Booking> copy = new ArrayList<>(bookings.values());
        copy.sort(Comparator.comparing(Booking::id));
        return List.copyOf(copy);
    }
}
