package fso.decor;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AnkiConnectHandlerTest {
    // Every HttpClient starts a "HttpClient-<n>-SelectorManager" thread, so counting them counts live clients.
    private static long httpClientThreads() {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(t -> t.getName().startsWith("HttpClient-") && t.getName().endsWith("-SelectorManager"))
                .count();
    }

    @Test
    void getInstanceReturnsTheSameHandlerForTheSameHash() {
        String hash = "testhash_handler_" + System.nanoTime();
        assertSame(AnkiConnectHandler.getInstance(hash), AnkiConnectHandler.getInstance(hash));
        assertNotSame(AnkiConnectHandler.getInstance(hash), AnkiConnectHandler.getInstance(hash + "_other"));
    }

    @Test
    void repeatedGetInstanceDoesNotCreateNewHttpClients() {
        // MainContainer polls Anki's status through getInstance every 10 seconds.
        String hash = "testhash_leak_" + System.nanoTime();
        AnkiConnectHandler.getInstance(hash);
        long before = httpClientThreads();

        for (int i = 0; i < 25; i++)
            AnkiConnectHandler.getInstance(hash);

        assertEquals(before, httpClientThreads());
    }
}
