package fso.decor;

import com.sun.net.httpserver.HttpServer;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import javax.swing.SwingUtilities;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class DeepSeekTest {
    private HttpServer server;
    private DeepSeekClient client;
    private final List<Integer> statuses = new ArrayList<>();
    private String reply = "";
    private String lastBody;
    private String lastAuthorization;
    private int requests = 0;

    @BeforeEach
    void setUp() throws IOException {
        GlobalConfig.setTestMode(true);
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            lastBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            lastAuthorization = exchange.getRequestHeaders().getFirst("Authorization");
            int status = requests < statuses.size() ? statuses.get(requests) : 200;
            requests++;
            JSONObject body = status == 200
                    ? new JSONObject().put("choices", new JSONArray().put(new JSONObject()
                            .put("message", new JSONObject().put("content", reply))))
                    : new JSONObject().put("error", new JSONObject().put("message", "some reason"));
            byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        client = new DeepSeekClient(URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/"));
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void sendsRegionAndReadsLatexUnchanged() throws Exception {
        reply = "<card><front>Prop: \\( \\frac{a}{b} \\) and \\( \\beta \\)</front><back></back></card>";
        DeepSeekClient.Request request = new DeepSeekClient.Request();
        request.regionImages.add(new byte[]{1, 2, 3});
        request.instructions = "write in Portuguese";
        request.exampleFronts = List.of("Def: call option");
        request.drafts = List.of(new Pair<>("my draft", ""));

        List<Pair<String, String>> cards = client.writeCards("key", request);

        assertEquals(1, cards.size());
        assertEquals("Prop: \\( \\frac{a}{b} \\) and \\( \\beta \\)", cards.get(0).first);
        assertEquals("", cards.get(0).second);
        assertEquals("Bearer key", lastAuthorization);
        JSONArray content = new JSONObject(lastBody).getJSONArray("messages").getJSONObject(1).getJSONArray("content");
        assertEquals("data:image/jpeg;base64,AQID",
                content.getJSONObject(1).getJSONObject("image_url").getString("url"));
        String text = content.getJSONObject(2).getString("text");
        assertTrue(text.contains("write in Portuguese"));
        assertTrue(text.contains("Def: call option"));
        assertTrue(text.contains("my draft"));
    }

    @Test
    void retriesWhenOverloaded() throws Exception {
        statuses.add(503);
        reply = "<card><front>eg</front><back></back></card>";
        assertEquals("eg", client.writeCards("key", new DeepSeekClient.Request()).get(0).first);
        assertEquals(2, requests);
    }

    @Test
    void doesNotRetryWrongKey() {
        statuses.add(401);
        IOException e = assertThrows(IOException.class, () -> client.writeCards("key", new DeepSeekClient.Request()));
        assertTrue(e.getMessage().contains("API key"));
        assertEquals(1, requests);
    }

    @Test
    void malformedKeyIsNotLeakedInTheError() {
        IOException e = assertThrows(IOException.class,
                () -> client.writeCards("sec\nret", new DeepSeekClient.Request()));
        assertFalse(e.getMessage().contains("sec"));
    }

    @Test
    void replyWithoutCardIsAnError() {
        reply = "Sorry";
        assertThrows(IOException.class, () -> client.writeCards("key", new DeepSeekClient.Request()));
    }

    @Test
    void parsesSeveralCardsAndEscapesStrayLessThan() {
        List<Pair<String, String>> cards = DeepSeekClient.parseCards(
                "<card>\n<front>\\(a<b\\)<br><b>x</b></front><back>y</back></card>\n<card><front>eg</front></card>");
        assertEquals(2, cards.size());
        assertEquals("\\(a&lt;b\\)<br><b>x</b>", cards.get(0).first);
        assertEquals("y", cards.get(0).second);
        assertEquals("", cards.get(1).second);
    }

    @Test
    void jobKeepsAnUnclaimedOutcomeForTheNextHandler() throws Exception {
        CountDownLatch offered = new CountDownLatch(1);
        List<String> received = new ArrayList<>();
        DeepSeekJob job = new DeepSeekJob(List.of(new Pair<>("a", ""), new Pair<>("b", "")),
                () -> List.of(new Pair<>("A", "")));
        SwingUtilities.invokeAndWait(() -> job.setHandlers(cards -> {
            offered.countDown();
            return false;
        }, error -> true));
        assertTrue(offered.await(5, TimeUnit.SECONDS));
        SwingUtilities.invokeAndWait(() -> job.setHandlers(cards -> {
            cards.forEach(card -> received.add(card.first));
            return true;
        }, error -> true));
        // the draft DeepSeek left out is kept
        assertEquals(List.of("A", "b"), received);
    }

    @Test
    void cancelledJobDeliversNothing() throws Exception {
        List<String> received = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            DeepSeekJob job = new DeepSeekJob(List.of(), () -> List.of(new Pair<>("A", "")));
            job.setHandlers(cards -> received.add("cards"), error -> received.add("error"));
            job.cancel();
        });
        Thread.sleep(200);
        SwingUtilities.invokeAndWait(() -> {});
        assertTrue(received.isEmpty());
    }

    @Test
    void cropsRegionButNeverToNothing() throws IOException {
        BufferedImage page = new BufferedImage(100, 1000, BufferedImage.TYPE_INT_RGB);
        assertEquals(300, ImageIO.read(new ByteArrayInputStream(CardRegion.crop(page, 0.2, 0.5))).getHeight());
        assertEquals(40, ImageIO.read(new ByteArrayInputStream(CardRegion.crop(page, 1, 1))).getHeight());
    }

    @Test
    void regionEndsAreOrdered() {
        CardRegion region = new CardRegion(null, 3, 0.2, 2, 0.7, null);
        assertEquals(2, region.startPage);
        assertEquals(0.7, region.start);
        assertEquals(3, region.endPage);
        assertEquals(0.2, region.end);
    }

    @Test
    void examplesSkipEgImagesAndDuplicates() {
        assertEquals(List.of("Def: basis"), CardRegion.pickExamples(
                List.of("eg", "eg<br>", "eg - see proof", "Def: basis<br>", "Def: basis", "<img src=\"x.jpg\">")));
    }

    @Test
    void contextPagesAreSentBeforeTheRegion() {
        DeepSeekClient.Request request = new DeepSeekClient.Request();
        request.regionImages.add(new byte[]{1, 2, 3});
        request.contextPages.add(new byte[]{4, 5, 6});
        JSONArray content = DeepSeekClient.buildBody(request).getJSONArray("messages").getJSONObject(1)
                .getJSONArray("content");
        assertTrue(content.getJSONObject(1).getJSONObject("image_url").getString("url").endsWith(",BAUG"));
        assertTrue(content.getJSONObject(3).getJSONObject("image_url").getString("url").endsWith(",AQID"));
    }

    @Test
    void sendsTheConfiguredPagesWithinTheBook(@TempDir File folder) throws Exception {
        File pdf = new File(folder, "book.pdf");
        try (PDDocument document = new PDDocument()) {
            for (int i = 0; i < 5; i++)
                document.addPage(new PDPage(new PDRectangle(72, 72)));
            document.save(pdf);
        }
        PdfManager pdfManager = new PdfManager(pdf, folder);
        Book book = new Book(pdfManager.getPdfHash());
        for (int i = 0; i < 5; i++)
            book.addBlankPage(pdfManager);
        try {
            GlobalConfig.setDeepSeekContextPages(1, 1);
            assertEquals(3, contextPages(book, 3, 3));
            assertEquals(4, contextPages(book, 2, 3));
            assertEquals(2, contextPages(book, 1, 1));
            assertEquals(2, contextPages(book, 5, 5));
            GlobalConfig.setDeepSeekContextPages(0, 2);
            assertEquals(3, contextPages(book, 2, 2));
        } finally {
            Files.deleteIfExists(new File(GlobalConfig.getBaseFolder(), "deepseek-context-pages-test").toPath());
        }
        assertEquals(1, GlobalConfig.getDeepSeekPagesBefore());
        assertEquals(1, GlobalConfig.getDeepSeekPagesAfter());
    }

    private static int contextPages(Book book, int startPage, int endPage) throws IOException {
        return new CardRegion(book, startPage, 0.2, endPage, 0.8, null)
                .buildRequest(List.of(), List.of()).contextPages.size();
    }

    @Test
    void editedRulesAreUsedAndCanBeReset() throws IOException {
        assertEquals(DeepSeekClient.DEFAULT_RULES, GlobalConfig.getDeepSeekRules());
        GlobalConfig.setDeepSeekRules("my rules");
        try {
            DeepSeekClient.Request request = new DeepSeekClient.Request();
            request.rules = GlobalConfig.getDeepSeekRules();
            String system = DeepSeekClient.buildBody(request).getJSONArray("messages").getJSONObject(0).getString("content");
            assertTrue(system.startsWith("my rules"));
            assertTrue(system.contains("<card><answer>answer</answer><front>"));  // the reply format can't be edited away
        } finally {
            GlobalConfig.setDeepSeekRules(DeepSeekClient.DEFAULT_RULES);
        }
        assertEquals(DeepSeekClient.DEFAULT_RULES, GlobalConfig.getDeepSeekRules());
    }

    @Test
    void costFollowsTokensAndPeakHours() {
        Instant sunday = Instant.parse("2026-12-27T02:00:00Z");
        Instant mondayPeak = Instant.parse("2026-12-28T02:00:00Z");
        Instant mondayOffPeak = Instant.parse("2026-12-28T04:00:00Z");
        assertEquals(0.753, DeepSeekUsage.cost(1_000_000, 1_000_000, 1_000_000, sunday), 1e-9);
        assertEquals(1.506, DeepSeekUsage.cost(1_000_000, 1_000_000, 1_000_000, mondayPeak), 1e-9);
        assertEquals(0.753, DeepSeekUsage.cost(1_000_000, 1_000_000, 1_000_000, mondayOffPeak), 1e-9);
    }

    @Test
    void usageIsLoggedAndReadBack() throws IOException {
        Files.deleteIfExists(DeepSeekUsage.getFile());
        DeepSeekUsage.reload();
        try {
            DeepSeekUsage.record("{\"usage\":{\"prompt_tokens\":6000,\"prompt_cache_hit_tokens\":1000,"
                    + "\"completion_tokens\":50}}", Instant.parse("2026-11-15T12:00:00Z"));
            DeepSeekUsage.record("{\"usage\":{\"prompt_tokens\":1000,\"completion_tokens\":0}}",
                    Instant.parse("2026-12-15T12:00:00Z"));
            DeepSeekUsage.record("{}", Instant.now());
            DeepSeekUsage.reload();
            DeepSeekUsage.Summary summary = DeepSeekUsage.summarize(YearMonth.of(2026, 12));
            assertEquals(2, summary.requests);
            assertEquals(0.00015, summary.last, 1e-9);
            assertEquals(0.00015, summary.thisMonth, 1e-9);
            assertEquals(0.000783 + 0.00015, summary.total, 1e-9);
        } finally {
            Files.deleteIfExists(DeepSeekUsage.getFile());
            DeepSeekUsage.reload();
        }
    }

    @Test
    void contextPagesAreShrunkButNeverEnlarged() throws IOException {
        BufferedImage large = ImageIO.read(new ByteArrayInputStream(
                CardRegion.shrink(new BufferedImage(1653, 2338, BufferedImage.TYPE_INT_RGB))));
        assertEquals(1093, large.getWidth());
        assertEquals(1546, large.getHeight());
        BufferedImage small = ImageIO.read(new ByteArrayInputStream(
                CardRegion.shrink(new BufferedImage(300, 400, BufferedImage.TYPE_INT_RGB))));
        assertEquals(300, small.getWidth());
        assertEquals(400, small.getHeight());
    }

    @Test
    void autoStartIsOnByDefault() throws IOException {
        File file = new File(GlobalConfig.getBaseFolder(), "deepseek-auto-start-test");
        Files.deleteIfExists(file.toPath());
        try {
            assertTrue(GlobalConfig.isDeepSeekAutoStart());
            GlobalConfig.setDeepSeekAutoStart(false);
            assertFalse(GlobalConfig.isDeepSeekAutoStart());
            GlobalConfig.setDeepSeekAutoStart(true);
            assertTrue(GlobalConfig.isDeepSeekAutoStart());
        } finally {
            Files.deleteIfExists(file.toPath());
        }
    }

    @Test
    void readsBalance() throws IOException {
        assertEquals("$4.20", DeepSeekClient.parseBalance("{\"is_available\":true,\"balance_infos\":"
                + "[{\"currency\":\"USD\",\"total_balance\":\"4.20\"}]}"));
        assertEquals("CNY 110.00 + $1.00", DeepSeekClient.parseBalance("{\"balance_infos\":"
                + "[{\"currency\":\"CNY\",\"total_balance\":\"110.00\"},{\"currency\":\"USD\",\"total_balance\":\"1.00\"}]}"));
        assertThrows(IOException.class, () -> DeepSeekClient.parseBalance("{}"));
    }

    @Test
    void settingsAreStoredAndCleared() throws IOException {
        GlobalConfig.setDeepSeekApiKey(" abc \n");
        assertEquals("abc", GlobalConfig.getDeepSeekApiKey());
        GlobalConfig.setDeepSeekApiKey("");

        GlobalConfig config = GlobalConfig.getInstance("testhash_deepseek");
        assertEquals("", config.getDeepSeekInstructions());
        config.setDeepSeekInstructions("only\nquestions");
        assertEquals("only\nquestions", config.getDeepSeekInstructions());
        config.setDeepSeekInstructions("");
        assertEquals("", config.getDeepSeekInstructions());
    }

    @Test
    void answerWrittenBeforeTheFrontIsIgnored() {
        List<Pair<String, String>> cards = DeepSeekClient.parseCards(
                "<card><answer>\\( A \\Rightarrow A \\)</answer><front>Prop: self-implication</front><back></back></card>");
        assertEquals(1, cards.size());
        assertEquals("Prop: self-implication", cards.get(0).first);
        assertEquals("", cards.get(0).second);
    }
}
