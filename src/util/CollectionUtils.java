package util;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Predicate;
import model.Vehicle;
import service.Reportable;

/**
 * Generic utility methods demonstrating bounded type parameters,
 * upper/lower bounded wildcards (? extends / ? super), and type-safe collections.
 */
public final class CollectionUtils {

    private CollectionUtils() {
    }

    /**
     * Bounded type parameter: works on any list of Reportable domain objects.
     */
    public static <T extends Reportable> String joinReports(List<T> items, String title) {
        StringBuilder sb = new StringBuilder();
        sb.append(ConsoleFormatter.subHeader(title)).append('\n');
        if (items == null || items.isEmpty()) {
            sb.append("  No reportable entries available.\n");
        } else {
            for (T item : items) {
                sb.append(item.generateReport()).append('\n');
            }
        }
        return sb.toString();
    }

    /**
     * Upper-bounded wildcard (? extends Vehicle): accepts List<Bike>, List<Car>, List<Truck>, or List<Vehicle>.
     */
    public static double sumVehicleHourlyRates(List<? extends Vehicle> vehicles) {
        if (vehicles == null) {
            return 0.0;
        }
        double total = 0.0;
        for (Vehicle vehicle : vehicles) {
            total += vehicle.getHourlyRate();
        }
        return total;
    }

    /**
     * PECS (Producer Extends, Consumer Super): copies items matching a predicate
     * from a covariant source list into a contravariant destination list.
     */
    public static <T> int copyMatching(
            List<? extends T> source,
            List<? super T> destination,
            Predicate<? super T> filter) {
        if (source == null || destination == null || filter == null) {
            return 0;
        }
        int copied = 0;
        for (T item : source) {
            if (filter.test(item)) {
                destination.add(item);
                copied++;
            }
        }
        return copied;
    }

    /**
     * Returns a sorted copy of any Comparable element list without mutating the source.
     */
    public static <T extends Comparable<? super T>> List<T> sortedCopy(List<T> items) {
        List<T> copy = new ArrayList<>(items);
        Collections.sort(copy);
        return copy;
    }
}
