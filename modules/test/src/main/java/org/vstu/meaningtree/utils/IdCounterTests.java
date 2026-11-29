package org.vstu.meaningtree.utils;

import org.junit.jupiter.api.Test;
import org.vstu.meaningtree.nodes.Node;
import org.vstu.meaningtree.nodes.expressions.identifiers.SimpleIdentifier;
import org.vstu.meaningtree.utils.tokens.Token;
import org.vstu.meaningtree.utils.tokens.TokenType;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.LongSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Нумерация id узлов и токенов: общий счётчик по умолчанию и изолированные области потоков,
 * которые позволяют выполнять несколько трансляций параллельно с детерминированными id.
 */
public class IdCounterTests {
    @Test
    void globalCounterIsSharedAndResettable() {
        IdCounter counter = new IdCounter();
        assertEquals(1, counter.next());
        assertEquals(2, counter.next());
        counter.reset(10);
        assertEquals(11, counter.next());
        counter.advance(20);
        assertEquals(21, counter.next());
        counter.advance(5);
        assertEquals(22, counter.next(), "advance never moves the counter backwards");
    }

    @Test
    void threadScopeIsIsolatedFromGlobalCounter() {
        IdCounter counter = new IdCounter();
        counter.reset(100);
        counter.enterThreadScope(0);
        try {
            assertTrue(counter.inThreadScope());
            assertEquals(1, counter.next());
            counter.reset(50);
            assertEquals(51, counter.next());
            counter.advance(70);
            assertEquals(71, counter.next());
        } finally {
            counter.exitThreadScope();
        }
        assertFalse(counter.inThreadScope());
        assertEquals(101, counter.next(), "scoped calls must not touch the global counter");
    }

    @Test
    void threadScopeOfOneThreadIsInvisibleToOthers() throws Exception {
        IdCounter counter = new IdCounter();
        counter.enterThreadScope(1000);
        try {
            ExecutorService pool = Executors.newSingleThreadExecutor();
            try {
                assertEquals(1, pool.submit(counter::next).get());
            } finally {
                pool.shutdown();
            }
            assertEquals(1001, counter.next());
        } finally {
            counter.exitThreadScope();
        }
    }

    @Test
    void parallelNodeScopesProduceSameIdsAsSequentialRun() throws Exception {
        List<Long> sequential = inNodeScope(() -> new SimpleIdentifier("x").getId());
        assertEquals(expectedIds(), sequential);
        assertParallelRunsMatch(() -> inNodeScope(() -> new SimpleIdentifier("x").getId()), sequential);
    }

    @Test
    void parallelTokenScopesProduceSameIdsAsSequentialRun() throws Exception {
        List<Long> sequential = inTokenScope(() -> new Token("x", TokenType.IDENTIFIER).getId());
        assertEquals(expectedIds(), sequential);
        assertParallelRunsMatch(() -> inTokenScope(() -> new Token("x", TokenType.IDENTIFIER).getId()), sequential);
    }

    @Test
    void freshCloneUsesThreadScope() {
        Node.enterThreadIdScope(0);
        try {
            SimpleIdentifier original = new SimpleIdentifier("x");
            assertEquals(1, original.getId());
            assertEquals(2, original.freshClone().getId());
        } finally {
            Node.exitThreadIdScope();
        }
    }

    private static final int IDS_PER_RUN = 2000;
    private static final int THREADS = 4;

    private static List<Long> expectedIds() {
        List<Long> ids = new ArrayList<>();
        for (long i = 1; i <= IDS_PER_RUN; i++) ids.add(i);
        return ids;
    }

    private static List<Long> inNodeScope(LongSupplier create) {
        Node.enterThreadIdScope(0);
        try {
            return collect(create);
        } finally {
            Node.exitThreadIdScope();
        }
    }

    private static List<Long> inTokenScope(LongSupplier create) {
        Token.enterThreadIdScope(0);
        try {
            return collect(create);
        } finally {
            Token.exitThreadIdScope();
        }
    }

    private static List<Long> collect(LongSupplier create) {
        List<Long> ids = new ArrayList<>(IDS_PER_RUN);
        for (int i = 0; i < IDS_PER_RUN; i++) ids.add(create.getAsLong());
        return ids;
    }

    private static void assertParallelRunsMatch(Callable<List<Long>> run, List<Long> expected) throws Exception {
        CyclicBarrier start = new CyclicBarrier(THREADS);
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        try {
            List<Future<List<Long>>> futures = new ArrayList<>();
            for (int i = 0; i < THREADS; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return run.call();
                }));
            }
            for (Future<List<Long>> future : futures) {
                assertEquals(expected, future.get());
            }
        } finally {
            pool.shutdown();
        }
    }
}
