package dev.holdrow.catalog;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Function;

/**
 * Lets everybody who asks the same question at the same time share one answer.
 *
 * <p>An answer is never older than the question: who asks while the database is already reading waits for the next
 * reading, together with all others who came in the meantime. So however many people look at a hall, it is read by one
 * connection, and nobody sees a seat as free that they knew was taken.
 */
final class SharedReads<K, V> {

    private final Function<K, V> source;
    private final ConcurrentMap<K, CompletableFuture<V>> reading = new ConcurrentHashMap<>();
    private final ConcurrentMap<K, CompletableFuture<V>> next = new ConcurrentHashMap<>();

    SharedReads(Function<K, V> source) {
        this.source = source;
    }

    V get(K key) {
        CompletableFuture<V> mine = new CompletableFuture<>();
        CompletableFuture<V> first = next.putIfAbsent(key, mine);
        if (first != null) {
            return answer(first);
        }
        CompletableFuture<V> before = reading.get(key);
        if (before != null) {
            before.exceptionally(failure -> null).join();
        }
        // In this order: who no longer finds this one as the next must find it as the one that is reading.
        reading.put(key, mine);
        next.remove(key, mine);
        try {
            mine.complete(source.apply(key));
        } catch (RuntimeException | Error e) {
            mine.completeExceptionally(e);
        } finally {
            reading.remove(key, mine);
        }
        return answer(mine);
    }

    private static <V> V answer(CompletableFuture<V> shared) {
        try {
            return shared.join();
        } catch (CompletionException e) {
            if (e.getCause() instanceof RuntimeException failure) {
                throw failure;
            }
            throw e;
        }
    }
}
