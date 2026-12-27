package se.orassh.jdbc;

import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.sql.SQLTimeoutException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StatementQueueTest {

    private final StatementQueue queue = new StatementQueue();

    private static void eventually(java.util.function.BooleanSupplier condition) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > end) {
                throw new AssertionError("condition was never true");
            }
            Thread.sleep(5);
        }
    }

    private CompletableFuture<Void> acquireInThread(StatementQueue.Wait wait, List<String> order, String name) {
        return CompletableFuture.runAsync(() -> {
            try {
                queue.acquire(wait);
                order.add(name);
            } catch (SQLException e) {
                throw new RuntimeException(e);
            }
        });
    }

    private static SQLException failureOf(CompletableFuture<Void> f) throws Exception {
        try {
            f.get(10, TimeUnit.SECONDS);
            throw new AssertionError("no exception");
        } catch (ExecutionException e) {
            return (SQLException) e.getCause().getCause();
        }
    }

    @Test
    void aFreeQueueLetsTheFirstStatementStraightIn() throws Exception {
        queue.acquire(queue.newWait(0));
        queue.release();
        queue.acquire(queue.newWait(0));
    }

    @Test
    void statementsRunOneAtATimeInTheOrderTheyCame() throws Exception {
        queue.acquire(queue.newWait(0));
        List<String> order = Collections.synchronizedList(new ArrayList<>());
        StatementQueue.Wait second = queue.newWait(0);
        StatementQueue.Wait third = queue.newWait(0);
        CompletableFuture<Void> f2 = acquireInThread(second, order, "second");
        Thread.sleep(100);
        CompletableFuture<Void> f3 = acquireInThread(third, order, "third");
        Thread.sleep(100);
        assertTrue(order.isEmpty());
        queue.release();
        f2.get(10, TimeUnit.SECONDS);
        Thread.sleep(100);
        assertEquals(List.of("second"), order);
        queue.release();
        f3.get(10, TimeUnit.SECONDS);
        assertEquals(List.of("second", "third"), order);
    }

    @Test
    void cancellingAWaitingStatementMakesItLeaveWithAnException() throws Exception {
        queue.acquire(queue.newWait(0));
        StatementQueue.Wait waiting = queue.newWait(0);
        CompletableFuture<Void> f = acquireInThread(waiting, new ArrayList<>(), "x");
        Thread.sleep(100);
        waiting.cancel();
        SQLException e = failureOf(f);
        assertEquals("HY008", e.getSQLState());
        queue.release(); // the one that ran was not touched: the next can still get in
        queue.acquire(queue.newWait(0));
    }

    @Test
    void aCancelledStatementDoesNotBlockTheOnesBehindIt() throws Exception {
        queue.acquire(queue.newWait(0));
        StatementQueue.Wait first = queue.newWait(0);
        List<String> order = Collections.synchronizedList(new ArrayList<>());
        CompletableFuture<Void> f1 = acquireInThread(first, order, "first");
        Thread.sleep(100);
        CompletableFuture<Void> f2 = acquireInThread(queue.newWait(0), order, "second");
        Thread.sleep(100);
        first.cancel();
        failureOf(f1);
        queue.release();
        f2.get(10, TimeUnit.SECONDS);
        assertEquals(List.of("second"), order);
    }

    @Test
    void theTimeoutCountsTheWaitingTime() throws Exception {
        queue.acquire(queue.newWait(0));
        SQLException e = assertThrows(SQLException.class, () -> queue.acquire(queue.newWait(100)));
        assertInstanceOf(SQLTimeoutException.class, e);
        assertEquals("HYT00", e.getSQLState());
    }

    @Test
    void aTimedOutStatementLeavesTheQueue() throws Exception {
        queue.acquire(queue.newWait(0));
        assertThrows(SQLTimeoutException.class, () -> queue.acquire(queue.newWait(50)));
        queue.release();
        queue.acquire(queue.newWait(1000)); // not held up by the one that gave up
    }

    @Test
    void closingTheQueueWakesEveryoneWaitingAndRefusesNewOnes() throws Exception {
        queue.acquire(queue.newWait(0));
        CompletableFuture<Void> f1 = acquireInThread(queue.newWait(0), new ArrayList<>(), "a");
        CompletableFuture<Void> f2 = acquireInThread(queue.newWait(0), new ArrayList<>(), "b");
        Thread.sleep(100);
        queue.close();
        assertEquals("08003", failureOf(f1).getSQLState());
        assertEquals("08003", failureOf(f2).getSQLState());
        assertEquals("08003", assertThrows(SQLException.class, () -> queue.acquire(queue.newWait(0))).getSQLState());
    }

    private static final class FakeHolder implements StatementQueue.Holder {
        final AtomicInteger requests = new AtomicInteger();
        volatile boolean over;
        @Override public void requestSpill() { requests.incrementAndGet(); }
        @Override public boolean isOver() { return over; }
    }

    @Test
    void aWaitingStatementAsksTheHalfReadResultInFrontOfItToReadAhead() throws Exception {
        queue.acquire(queue.newWait(0));
        FakeHolder holder = new FakeHolder();
        queue.holding(holder);
        assertEquals(0, holder.requests.get());
        CompletableFuture<Void> f = acquireInThread(queue.newWait(0), new ArrayList<>(), "x");
        eventually(() -> holder.requests.get() == 1);
        Thread.sleep(100);
        assertEquals(1, holder.requests.get(), "asked once");
        queue.release();
        f.get(10, TimeUnit.SECONDS);
    }

    @Test
    void aResultThatIsRegisteredAfterSomeoneStartedWaitingIsAskedAtOnce() throws Exception {
        queue.acquire(queue.newWait(0));
        CompletableFuture<Void> f = acquireInThread(queue.newWait(0), new ArrayList<>(), "x");
        Thread.sleep(100);
        FakeHolder holder = new FakeHolder();
        queue.holding(holder);
        eventually(() -> holder.requests.get() == 1);
        queue.release();
        f.get(10, TimeUnit.SECONDS);
    }

    @Test
    void nobodyIsAskedWhenNoOneWaits() throws Exception {
        queue.acquire(queue.newWait(0));
        FakeHolder holder = new FakeHolder();
        queue.holding(holder);
        Thread.sleep(100);
        assertEquals(0, holder.requests.get());
    }

    @Test
    void aResultThatIsOverIsNotAskedAndDoesNotStayRegistered() throws Exception {
        queue.acquire(queue.newWait(0));
        FakeHolder over = new FakeHolder();
        over.over = true;
        queue.holding(over);
        CompletableFuture<Void> f = acquireInThread(queue.newWait(0), new ArrayList<>(), "x");
        Thread.sleep(100);
        assertEquals(0, over.requests.get());
        queue.release();
        f.get(10, TimeUnit.SECONDS);
    }

    @Test
    void aPatientWaitDoesNotHurryTheHolder() throws Exception {
        queue.acquire(queue.newWait(0));
        FakeHolder holder = new FakeHolder();
        queue.holding(holder);
        assertThrows(SQLTimeoutException.class, () -> queue.acquire(queue.newPatientWait(100)));
        assertEquals(0, holder.requests.get());
    }

    @Test
    void aReleasedHolderIsForgottenByTheNextStatement() throws Exception {
        queue.acquire(queue.newWait(0));
        FakeHolder holder = new FakeHolder();
        queue.holding(holder);
        queue.release();
        queue.acquire(queue.newWait(0)); // a statement without a result registers nothing
        CountDownLatch waiter = new CountDownLatch(1);
        CompletableFuture<Void> f = CompletableFuture.runAsync(() -> {
            try {
                waiter.countDown();
                queue.acquire(queue.newWait(0));
            } catch (SQLException e) {
                throw new RuntimeException(e);
            }
        });
        waiter.await();
        Thread.sleep(100);
        assertEquals(0, holder.requests.get());
        assertFalse(f.isDone());
        queue.release();
        f.get(10, TimeUnit.SECONDS);
    }
}
