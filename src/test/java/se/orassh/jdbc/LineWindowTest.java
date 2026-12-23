package se.orassh.jdbc;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LineWindowTest {

    private final AtomicLong now = new AtomicLong(1_000);
    private final LineWindow window = new LineWindow(now::get);

    @Test
    void handsOutLinesInOrder() throws Exception {
        window.put("a");
        window.put("b");
        assertEquals("a", window.poll(-1));
        assertEquals("b", window.poll(-1));
    }

    @Test
    void returnsNullWhenTheDeadlineHasPassedAndNothingIsWaiting() throws Exception {
        assertNull(window.poll(now.get()));
        assertNull(window.poll(now.get() - 5));
    }

    @Test
    void returnsWaitingLinesEvenWhenTheDeadlineHasPassed() throws Exception {
        window.put("a");
        assertEquals("a", window.poll(0));
    }

    @Test
    void returnsEofOnlyWhenTheProducerEndedAndEverythingIsRead() throws Exception {
        window.put("a");
        window.end();
        assertTrue(window.hasEnded());
        assertEquals("a", window.poll(-1));
        assertSame(LineChannel.EOF, window.poll(-1));
    }

    @Test
    void holdsTheProducerBackWhenTheWindowIsFull() throws Exception {
        window.setWindow(2);
        window.put("a");
        window.put("b");
        AtomicBoolean third = new AtomicBoolean();
        Thread producer = new Thread(() -> {
            try {
                window.put("c");
                third.set(true);
            } catch (InterruptedException ignored) {
                // test over
            }
        });
        producer.start();
        Thread.sleep(100);
        assertFalse(third.get());
        assertEquals("a", window.poll(-1));
        producer.join(5000);
        assertTrue(third.get());
        assertEquals("b", window.poll(-1));
        assertEquals("c", window.poll(-1));
    }

    @Test
    void aWindowOfZeroIsOne() throws Exception {
        window.setWindow(0);
        window.put("a");
        assertEquals("a", window.poll(-1));
    }

    @Test
    void discardDropsWaitingLinesAndLetsTheProducerGo() throws Exception {
        window.setWindow(1);
        window.put("a");
        window.discard();
        window.put("b");
        assertEquals("b", window.poll(-1));
    }

    @Test
    void abandonLetsABlockedProducerAndReaderGo() throws Exception {
        window.setWindow(1);
        window.put("a");
        Thread producer = new Thread(() -> {
            try {
                window.put("b");
            } catch (InterruptedException ignored) {
                // test over
            }
        });
        producer.start();
        Thread.sleep(100);
        window.abandon();
        producer.join(5000);
        assertFalse(producer.isAlive());
        window.poll(-1);
        window.poll(-1);
        assertSame(LineChannel.EOF, window.poll(-1));
    }
}
