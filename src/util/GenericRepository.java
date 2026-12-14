package util;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Type-safe generic repository demonstrating generic class design and diamond operator usage.
 *
 * @param <T> domain entity type managed by this repository
 */
public class GenericRepository<T> {

    private final List<T> items;
    private final Map<String, T> indexByKey;
    private final Function<T, String> keyExtractor;

    public GenericRepository(Function<T, String> keyExtractor) {
        this.items = new ArrayList<>();
        this.indexByKey = new LinkedHashMap<>();
        this.keyExtractor = keyExtractor;
    }

    public synchronized void addOrReplace(T item) {
        if (item == null) {
            return;
        }
        String key = keyExtractor.apply(item);
        if (key != null && indexByKey.containsKey(key)) {
            T previous = indexByKey.get(key);
            int idx = items.indexOf(previous);
            if (idx >= 0) {
                items.set(idx, item);
            }
            indexByKey.put(key, item);
        } else {
            items.add(item);
            if (key != null) {
                indexByKey.put(key, item);
            }
        }
    }

    public synchronized T findByKey(String key) {
        return key == null ? null : indexByKey.get(key);
    }

    public synchronized List<T> findAllMatching(Predicate<? super T> predicate) {
        List<T> result = new ArrayList<>();
        for (T item : items) {
            if (predicate.test(item)) {
                result.add(item);
            }
        }
        return result;
    }

    public synchronized boolean removeByKey(String key) {
        if (key == null) {
            return false;
        }
        T removed = indexByKey.remove(key);
        return removed != null && items.remove(removed);
    }

    public synchronized List<T> getAllCopy() {
        return new ArrayList<>(items);
    }

    public synchronized int size() {
        return items.size();
    }

    public synchronized void clear() {
        items.clear();
        indexByKey.clear();
    }
}
