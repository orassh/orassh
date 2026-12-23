package se.orassh.jdbc;

/** Pausing, as a seam so that code that waits can be tested without waiting. */
interface Sleeper {

    Sleeper THREAD = millis -> {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    };

    void sleep(long millis);
}
