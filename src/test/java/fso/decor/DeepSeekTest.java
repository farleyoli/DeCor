package fso.decor;

import com.sun.net.httpserver.HttpServer;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import javax.swing.SwingUtilities;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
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
                List.of("eg", "eg<br>", "Def: basis<br>", "Def: basis", "<img src=\"x.jpg\">")));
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
}
