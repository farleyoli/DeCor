package fso.decor;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Asks DeepSeek to write the front (and, rarely, the back) of cards for a region of a PDF. */
public class DeepSeekClient {
    static final String DEFAULT_ADDRESS = "https://api.deepseek.com/chat/completions";
    // The only DeepSeek chat model that accepts images.
    static final String MODEL = "deepseek-flash";
    private static final int MAX_ATTEMPTS = 3;

    // Replies use tags rather than JSON: LaTeX backslashes are routinely mis-escaped inside JSON strings
    // (\frac silently becomes a form feed followed by "rac").
    private static final Pattern CARD = Pattern.compile("<card>(.*?)</card>", Pattern.DOTALL);
    private static final Pattern FRONT = Pattern.compile("<front>(.*?)</front>", Pattern.DOTALL);
    private static final Pattern BACK = Pattern.compile("<back>(.*?)</back>", Pattern.DOTALL);
    // Card fields are HTML, so any "<" that isn't simple formatting (e.g. a < b in a formula) must be escaped.
    private static final Pattern STRAY_LESS_THAN =
            Pattern.compile("<(?!/?(?:br|b|i|u|sub|sup|code|pre)\\s*/?>)", Pattern.CASE_INSENSITIVE);

    /** What the user can edit in Settings. The reply format is kept apart, as parsing depends on it. */
    static final String DEFAULT_RULES = String.join("\n",
            "You write Anki flashcards for a reader who marks regions of a PDF.",
            "When a card is reviewed, the front is shown first; the answer is the marked region of the page itself,",
            "displayed as an image. So the front only has to name or ask for what the region says, and the back is",
            "normally left empty.",
            "",
            "How to write the front:",
            "- Mathematical or otherwise formal content: 'Def: ...' for a definition or notation, 'Prop: ...' for any",
            "  proposition, theorem, lemma, corollary, formula or property. Follow with a short, specific description of",
            "  the thing, rarely a full sentence. Examples: 'Def: covariance of \\( X \\) and \\( Y \\)', 'Prop: put-call parity',",
            "  'Prop: integral of \\( f(\\alpha x + \\beta) \\)', 'Def: \\( f(x) = O(g(x)) \\) as \\( x \\) tends to \\( a \\)'.",
            "- A worked example or exercise: say what the problem is about, briefly and specifically, without the Def/Prop",
            "  prefix.",
            "- An exercise that asks to prove a stated result is different: the stated result is itself what the reader must",
            "  recall, so writing it on the front ruins the card. Write 'Prop: ' and the name or a description of the result",
            "  in words. For 'Show that |x + y| \\le |x| + |y|' write 'Prop: triangle inequality for real numbers', not",
            "  'Prove that \\( |x + y| \\le |x| + |y| \\)'.",
            "- Never write 'eg' (or 'e.g.', 'example') as a front. Only the reader does that; if a draft the reader typed",
            "  is 'eg', leave it exactly as it is.",
            "- Anything else (prose, programming, history, languages, ...): an ordinary short question or prompt,",
            "  without the Def/Prop prefix.",
            "- The front must be understandable on its own. It is reviewed months later, among cards from other books, by",
            "  someone who knows the subject but has not memorized this document's headings, numbering or private names.",
            "  From the front alone it must be clear what has to be recalled.",
            "- So do not simply copy the title the document gives something. Keep a name only if it is standard in the field",
            "  (like put-call parity). If it is the author's own label, vague or just a number ('Theorem 2.3', 'Main estimate',",
            "  'Second property'), say instead what the statement is about: which objects, in which situation, and what is",
            "  asked about them (a formula, a condition, a bound, ...). Never refer to 'the model above', 'this section', etc.",
            "  A title that does describe the statement in words is a good cue: reuse its wording, without any code or number",
            "  next to it, and add the subject if it is unclear without it.",
            "- Introduce notation that is not standard, using the surrounding pages to find out what it means.",
            "- Never give the answer away: do not state the formula, value or conclusion that the reader must recall. Say",
            "  what is asked, not what the result is: 'Prop: sign of the vega of a call', not 'Prop: the vega of a call is",
            "  positive'. This holds for every formula stated in the region, also in exercises: the front must be a cue in",
            "  words from which the reader can reconstruct the formula, never the formula itself or a part that reveals it.",
            "  For '(AB)^T = B^T A^T' write 'Prop: transpose of a product of matrices'. If being clear and not giving the answer away conflict, name the topic and the kind of result.",
            "- As short as these rules allow, and specific enough that only this region answers it.",
            "- Write in the language of the document.",
            "- Write math as LaTeX between \\( and \\), never between dollar signs. Use \\lt and \\gt for < and >.",
            "- No Markdown.",
            "",
            "Surrounding pages may be included. Use them only to understand the region (notation, assumptions, what a name",
            "refers to); write cards only about the marked region.",
            "",
            "Leave the back empty unless the region alone does not answer the front, or the instructions ask for it.",
            "Write exactly one card for the region, unless it clearly contains several separate definitions or",
            "propositions that should be recalled separately, or the reader's drafts or instructions ask otherwise.",
            "A list of separately stated results, such as the parts a), b), c) of an exercise, gets one card per result.");

    // The answer tag is ignored when parsing. Without thinking, the model copies the formula of a statement to be proved
    // onto the front, however firmly it is told not to; having to write the answer down first prevents that.
    private static final String REPLY_FORMAT = String.join("\n",
            "Reply with nothing but the cards, in this format:",
            "<card><answer>answer</answer><front>front text</front><back></back></card>",
            "The answer is what the reader must recall, in a few words or one formula: for a theorem or for an exercise that",
            "asks to prove something, the statement itself (not its proof). It is not shown to the reader. The front asks",
            "for that answer in words and must not contain it, unless a draft or the reader's extra instructions put it there.");

    /** Everything DeepSeek is told about one region. Images are JPEG files. */
    static class Request {
        final List<byte[]> regionImages = new ArrayList<>();
        final List<byte[]> contextPages = new ArrayList<>();  // whole pages in order, including those of the region
        byte[] questionImage;  // set if the front of the card is already an image cut out by the user
        String rules = DEFAULT_RULES;
        String pageText = "";
        String instructions = "";
        List<String> exampleFronts = new ArrayList<>();
        List<Pair<String, String>> drafts = new ArrayList<>();
    }

    private static final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
    private final URI address;

    DeepSeekClient() {
        // The property lets the app be tried against a stand-in server.
        this(URI.create(System.getProperty("decor.deepseek.address", DEFAULT_ADDRESS)));
    }

    DeepSeekClient(URI address) {
        this.address = address;
    }

    /** Blocks until DeepSeek answers. Errors have messages that can be shown to the user. */
    List<Pair<String, String>> writeCards(String apiKey, Request request) throws IOException, InterruptedException {
        HttpRequest http;
        try {
            http = HttpRequest.newBuilder(address)
                    .timeout(Duration.ofSeconds(90))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + apiKey)
                    .POST(HttpRequest.BodyPublishers.ofString(buildBody(request).toString()))
                    .build();
        } catch (IllegalArgumentException e) {
            // Not chained: the original message contains the key.
            throw new IOException("The DeepSeek API key contains invalid characters. Check it in Settings.");
        }

        for (int attempt = 1; ; attempt++) {
            String error;
            try {
                Instant sent = Instant.now();
                HttpResponse<String> response = client.send(http, HttpResponse.BodyHandlers.ofString());
                int status = response.statusCode();
                if (status == 200) {
                    DeepSeekUsage.record(response.body(), sent);  // billed even if the reply is unusable
                    return parseReply(response.body());
                }
                error = describeError(status, response.body());
                if (status != 429 && status < 500)
                    throw new FatalException(error);
            } catch (FatalException e) {
                throw e;
            } catch (IOException e) {
                error = "Could not reach DeepSeek: " + (e.getMessage() == null ? e.toString() : e.getMessage());
            }
            if (attempt == MAX_ATTEMPTS)
                throw new IOException(error);
            Thread.sleep(2000L * attempt);
        }
    }

    /** The account's balance as text, e.g. "$4.20". */
    String fetchBalance(String apiKey) throws IOException, InterruptedException {
        HttpResponse<String> response;
        try {
            response = client.send(HttpRequest.newBuilder(address.resolve("/user/balance"))
                    .timeout(Duration.ofSeconds(15))
                    .header("Authorization", "Bearer " + apiKey)
                    .build(), HttpResponse.BodyHandlers.ofString());
        } catch (IllegalArgumentException e) {
            throw new IOException("invalid API key");  // not chained: the original message contains the key
        }
        if (response.statusCode() != 200)
            throw new IOException(response.statusCode() == 401 ? "API key rejected" : "error " + response.statusCode());
        return parseBalance(response.body());
    }

    static String parseBalance(String body) throws IOException {
        try {
            JSONArray infos = new JSONObject(body).getJSONArray("balance_infos");
            List<String> amounts = new ArrayList<>();
            for (int i = 0; i < infos.length(); i++) {
                String currency = infos.getJSONObject(i).getString("currency");
                amounts.add((currency.equals("USD") ? "$" : currency + " ") + infos.getJSONObject(i).getString("total_balance"));
            }
            if (amounts.isEmpty())
                throw new IOException("unexpected reply");
            return String.join(" + ", amounts);
        } catch (JSONException e) {
            throw new IOException("unexpected reply", e);
        }
    }

    /** An error that trying again won't fix. */
    private static class FatalException extends IOException {
        FatalException(String message) {
            super(message);
        }
    }

    static JSONObject buildBody(Request request) {
        JSONArray content = new JSONArray();
        if (!request.contextPages.isEmpty()) {
            content.put(text("Whole consecutive pages of the PDF around the marked region, only as context:"));
            for (byte[] image : request.contextPages)
                content.put(image(image));
        }
        content.put(text("The marked region of the PDF, which the card is about:"));
        for (byte[] image : request.regionImages)
            content.put(image(image));
        if (request.questionImage != null) {
            content.put(text("The front of the card already shows the following image, cut out by the reader. Write a short "
                    + "text to go with it on the front:"));
            content.put(image(request.questionImage));
        }

        StringBuilder rest = new StringBuilder();
        if (!request.pageText.isBlank())
            rest.append("Text of the page(s) containing the region, only as context (formulas may be garbled):\n<<<\n")
                    .append(request.pageText.strip()).append("\n>>>\n\n");
        if (!request.exampleFronts.isEmpty()) {
            rest.append("Fronts of cards the reader already has in this deck. Match their style and "
                    + "length, but the rules above come first:\n");
            for (String front : request.exampleFronts)
                rest.append("- ").append(front).append("\n");
            rest.append("\n");
        }
        if (!request.drafts.isEmpty()) {
            rest.append("The reader already typed the following drafts. Return exactly one finished card for each, in the "
                    + "same order, completing or correcting it and keeping what it asks about:\n");
            for (Pair<String, String> draft : request.drafts)
                rest.append("<card><front>").append(draft.first).append("</front><back>").append(draft.second)
                        .append("</back></card>\n");
            rest.append("\n");
        }
        if (!request.instructions.isBlank())
            rest.append("Extra instructions from the reader for this deck. They take precedence over the general rules, "
                    + "except for the reply format:\n").append(request.instructions.strip()).append("\n\n");
        rest.append("Write the card or cards for the marked region. No front may contain the formula in its answer, unless a "
                + "draft or the extra instructions ask for it: name or describe the result in words instead.");
        content.put(text(rest.toString()));

        return new JSONObject()
                .put("model", MODEL)
                .put("thinking", new JSONObject().put("type", "disabled"))
                .put("temperature", 0.3)
                .put("max_tokens", 4000)
                .put("messages", new JSONArray()
                        .put(new JSONObject().put("role", "system").put("content", request.rules + "\n\n" + REPLY_FORMAT))
                        .put(new JSONObject().put("role", "user").put("content", content)));
    }

    private static JSONObject text(String text) {
        return new JSONObject().put("type", "text").put("text", text);
    }

    private static JSONObject image(byte[] jpeg) {
        String url = "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(jpeg);
        return new JSONObject().put("type", "image_url").put("image_url", new JSONObject().put("url", url));
    }

    private static List<Pair<String, String>> parseReply(String body) throws IOException {
        String content;
        try {
            content = new JSONObject(body).getJSONArray("choices").getJSONObject(0)
                    .getJSONObject("message").optString("content", "");
        } catch (JSONException e) {
            throw new IOException("DeepSeek sent an unexpected reply", e);
        }
        List<Pair<String, String>> cards = parseCards(content);
        if (cards.isEmpty())
            throw new IOException("DeepSeek replied without a card");
        return cards;
    }

    static List<Pair<String, String>> parseCards(String content) {
        List<Pair<String, String>> cards = new ArrayList<>();
        Matcher card = CARD.matcher(content);
        while (card.find()) {
            String front = field(FRONT, card.group(1));
            if (!front.isEmpty())
                cards.add(new Pair<>(front, field(BACK, card.group(1))));
        }
        return cards;
    }

    private static String field(Pattern pattern, String card) {
        Matcher matcher = pattern.matcher(card);
        return matcher.find() ? STRAY_LESS_THAN.matcher(matcher.group(1).strip()).replaceAll("&lt;") : "";
    }

    private static String describeError(int status, String body) {
        switch (status) {
            case 401: return "DeepSeek rejected the API key. Check it in Settings.";
            case 402: return "The DeepSeek account has no balance left.";
            case 429: return "DeepSeek's rate limit was reached.";
            default:
        }
        String detail = "";
        try {
            detail = ": " + new JSONObject(body).getJSONObject("error").getString("message");
        } catch (JSONException ignored) {
            // No readable explanation; the status code has to do.
        }
        return "DeepSeek returned error " + status + detail;
    }
}
