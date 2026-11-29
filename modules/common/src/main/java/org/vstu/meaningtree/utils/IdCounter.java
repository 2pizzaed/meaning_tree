package org.vstu.meaningtree.utils;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Генератор последовательных id (для узлов и токенов).
 * <p>
 * По умолчанию счётчик один на весь процесс — так же, как было раньше.
 * Поток может открыть собственную область нумерации ({@link #enterThreadScope(long)}):
 * пока она открыта, все id в этом потоке выдаются из его личного счётчика и не пересекаются
 * с другими потоками. Это позволяет нескольким независимым трансляциям выполняться параллельно
 * с детерминированными id. Область обязательно закрывать через {@link #exitThreadScope()}
 * (в {@code finally}), иначе поток из пула унаследует её в следующей задаче.
 */
public final class IdCounter {
    private volatile AtomicLong global = new AtomicLong();
    private final ThreadLocal<AtomicLong> threadScope = new ThreadLocal<>();

    private AtomicLong current() {
        AtomicLong scoped = threadScope.get();
        return scoped != null ? scoped : global;
    }

    public long next() {
        return current().incrementAndGet();
    }

    /** Следующий выданный id будет {@code startId + 1}. Действует на область потока, если она открыта. */
    public void reset(long startId) {
        AtomicLong scoped = threadScope.get();
        if (scoped != null) {
            scoped.set(startId);
        } else {
            global = new AtomicLong(startId);
        }
    }

    /** Гарантирует, что следующие id будут больше {@code minimum}. */
    public void advance(long minimum) {
        current().accumulateAndGet(minimum, Math::max);
    }

    /** Открывает собственную область нумерации для текущего потока. */
    public void enterThreadScope(long startId) {
        threadScope.set(new AtomicLong(startId));
    }

    /** Закрывает область нумерации текущего потока; дальше снова используется общий счётчик. */
    public void exitThreadScope() {
        threadScope.remove();
    }

    public boolean inThreadScope() {
        return threadScope.get() != null;
    }
}
