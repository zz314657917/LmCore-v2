package cc.mcstory.lmcore.internal.playerstate;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ThreadPoolExecutor;

final class PlayerStateOperationQueue {
    private final ThreadPoolExecutor executor;
    private final ConcurrentMap<UUID, CompletableFuture<?>> playerOperations = new ConcurrentHashMap<UUID, CompletableFuture<?>>();

    PlayerStateOperationQueue(ThreadPoolExecutor executor) {
        if (executor == null) {
            throw new IllegalArgumentException("executor is null");
        }
        this.executor = executor;
    }

    CompletableFuture<?> current(UUID playerId) {
        return playerOperations.get(playerId);
    }

    List<CompletableFuture<?>> snapshot() {
        return new ArrayList<CompletableFuture<?>>(playerOperations.values());
    }

    void remove(UUID playerId) {
        playerOperations.remove(playerId);
    }

    void clear() {
        playerOperations.clear();
    }

    <R> CompletableFuture<R> enqueue(UUID playerId, TaskSupplier<R> supplier) {
        while (true) {
            CompletableFuture<?> previous = playerOperations.get(playerId);
            CompletableFuture<R> next;
            if (previous == null) {
                next = schedule(supplier);
                if (playerOperations.putIfAbsent(playerId, next) == null) {
                    cleanupOperation(playerId, next);
                    return next;
                }
                continue;
            }
            next = previous.handle((ignored, throwable) -> null)
                    .thenCompose(ignored -> schedule(supplier));
            if (playerOperations.replace(playerId, previous, next)) {
                cleanupOperation(playerId, next);
                return next;
            }
        }
    }

    private <R> void cleanupOperation(UUID playerId, CompletableFuture<R> future) {
        future.whenComplete((result, throwable) -> {
            CompletableFuture<?> current = playerOperations.get(playerId);
            if (current == future) {
                playerOperations.remove(playerId, future);
            }
        });
    }

    private <R> CompletableFuture<R> schedule(TaskSupplier<R> supplier) {
        CompletableFuture<R> future = new CompletableFuture<R>();
        try {
            executor.execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        future.complete(invokeSupplier(supplier));
                    } catch (Throwable throwable) {
                        future.completeExceptionally(throwable);
                    }
                }
            });
        } catch (RuntimeException exception) {
            future.completeExceptionally(exception);
        }
        return future;
    }

    private <R> R invokeSupplier(TaskSupplier<R> supplier) {
        try {
            return supplier.get();
        } catch (RuntimeException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new RuntimeException(exception);
        }
    }
}

interface TaskSupplier<R> {
    R get() throws Exception;
}
