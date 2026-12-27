package fso.decor;

import org.apache.commons.text.StringEscapeUtils;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class AnkiConnectHandler {
    private static final Map<String, AnkiConnectHandler> map = new ConcurrentHashMap<>();
    private final String pdfHash;

    private String deckName = "";
    private String modelName = "";
    private final HttpClient client;

    private final String address = "http://127.0.0.1:8765";

    public static AnkiConnectHandler getInstance(String hash) {
        // computeIfAbsent only constructs a handler (and its HttpClient, which owns a thread) when none exists;
        // putIfAbsent(hash, new ...) built a new one on every call, leaking a client each time.
        return map.computeIfAbsent(hash, AnkiConnectHandler::new);
    }

    public AnkiConnectHandler(String hash) {
        this.pdfHash = hash;
        client = HttpClient.newHttpClient();
    }

    public boolean isConnected() {
        try {
            String requestString = "{\"action\": \"version\", \"version\": 6}";
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(new URI(address))
                    .headers("Content-Type", "text/plain;charset=UTF-8")
                    .POST(HttpRequest.BodyPublishers.ofString(requestString))
                    .build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            return response.statusCode() == 200;
        } catch (ConnectException e) {
            return false;
        } catch (URISyntaxException | IOException | InterruptedException e) {
            return false;
        }
    }

    /**
     * Sends one AnkiConnect request and returns its "result". Throws if Anki can't be reached or reports
     * an error, so callers never mistake a failed request for an empty result.
     */
    private Object invoke(String action, JSONObject params) throws IOException {
        JSONObject body = new JSONObject().put("action", action).put("version", 6);
        if (params != null)
            body.put("params", params);
        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(new URI(address))
                    .headers("Content-Type", "text/plain;charset=UTF-8")
                    .timeout(Duration.ofSeconds(60))
                    .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
                    .build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            JSONObject jo = new JSONObject(response.body());
            if (!jo.has("error") || !jo.isNull("error"))
                throw new IOException("AnkiConnect " + action + " failed: " + jo.opt("error"));
            return jo.opt("result");
        } catch (URISyntaxException e) {
            throw new IOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while calling AnkiConnect " + action, e);
        } catch (org.json.JSONException e) {
            throw new IOException("Unexpected AnkiConnect response to " + action, e);
        }
    }

    /** Names of all files in Anki's media folder matching a glob pattern such as "*.jpg". */
    public List<String> getMediaFileNames(String pattern) throws IOException {
        Object result = invoke("getMediaFilesNames", new JSONObject().put("pattern", pattern));
        if (!(result instanceof JSONArray))
            throw new IOException("Unexpected AnkiConnect response to getMediaFilesNames");
        List<String> names = new ArrayList<>();
        for (Object o : (JSONArray) result)
            names.add(o.toString());
        return names;
    }

    /** The cardKey field of every note in Anki that has one, i.e. every DeCor note, whatever its note type. */
    public List<String> getAllCardKeys() throws IOException {
        Object found = invoke("findNotes", new JSONObject().put("query", "cardKey:_*"));
        if (!(found instanceof JSONArray))
            throw new IOException("Unexpected AnkiConnect response to findNotes");
        JSONArray ids = (JSONArray) found;
        List<String> cardKeys = new ArrayList<>();
        int chunkSize = 500;
        for (int start = 0; start < ids.length(); start += chunkSize) {
            JSONArray chunk = new JSONArray();
            for (int i = start; i < Math.min(ids.length(), start + chunkSize); i++)
                chunk.put(ids.get(i));
            Object infos = invoke("notesInfo", new JSONObject().put("notes", chunk));
            if (!(infos instanceof JSONArray) || ((JSONArray) infos).length() != chunk.length())
                throw new IOException("Unexpected AnkiConnect response to notesInfo");
            for (Object info : (JSONArray) infos) {
                JSONObject fields = info instanceof JSONObject ? ((JSONObject) info).optJSONObject("fields") : null;
                JSONObject cardKey = fields == null ? null : fields.optJSONObject("cardKey");
                if (cardKey != null)
                    cardKeys.add(cardKey.optString("value", ""));
            }
        }
        return cardKeys;
    }

    /** Fronts of the newest DeCor notes in a deck (and its subdecks), newest first. */
    public List<String> getRecentFronts(String deckName, String modelName, int limit) throws IOException {
        String query = "\"deck:" + deckName.replace("\\", "\\\\").replace("\"", "\\\"") + "\" \"note:" + modelName + "\"";
        Object found = invoke("findNotes", new JSONObject().put("query", query));
        if (!(found instanceof JSONArray))
            throw new IOException("Unexpected AnkiConnect response to findNotes");
        List<Long> ids = new ArrayList<>();
        for (Object id : (JSONArray) found)
            ids.add(((Number) id).longValue());
        ids.sort(Comparator.reverseOrder());  // note ids are creation times
        if (ids.size() > limit)
            ids = ids.subList(0, limit);
        if (ids.isEmpty())
            return new ArrayList<>();
        Object infos = invoke("notesInfo", new JSONObject().put("notes", new JSONArray(ids)));
        if (!(infos instanceof JSONArray))
            throw new IOException("Unexpected AnkiConnect response to notesInfo");
        List<String> fronts = new ArrayList<>();
        for (Object info : (JSONArray) infos) {
            JSONObject fields = info instanceof JSONObject ? ((JSONObject) info).optJSONObject("fields") : null;
            JSONObject front = fields == null ? null : fields.optJSONObject("front");
            if (front != null)
                fronts.add(front.optString("value", ""));
        }
        return fronts;
    }

    /** Deletes a file from Anki's media folder (AnkiConnect moves it to Anki's media trash). */
    public void deleteMediaFile(String fileName) throws IOException {
        invoke("deleteMediaFile", new JSONObject().put("filename", fileName));
    }

    public void addCard(String requestString) {
        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(new URI(address))
                    .headers("Content-Type", "text/plain;charset=UTF-8")
                    .POST(HttpRequest.BodyPublishers.ofString(requestString))
                    .build();
            client.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (URISyntaxException | IOException | InterruptedException e) {
            throw new RuntimeException(e);
        }
    }

    public Set<String> getImageFileNames() {
        try {
            String requestString = String.format("{\n" +
                    "    \"action\": \"getMediaFilesNames\",\n" +
                    "    \"version\": 6,\n" +
                    "    \"params\": {\n" +
                    "        \"pattern\": \"%s\"\n" +
                    "    }\n" +
                    "}", pdfHash.substring(pdfHash.length() - 38) + "_*.jpg");

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(new URI(address))
                    .headers("Content-Type", "text/plain;charset=UTF-8")
                    .POST(HttpRequest.BodyPublishers.ofString(requestString))
                    .build();

            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

            JSONObject jo = new JSONObject(response.body());
            if (!jo.get("error").toString().equals("null")) {
                System.out.println("Something went wrong when getting files names");
                return new HashSet<>();
            }
            HashSet<String> ret = new HashSet<>();
            ret.addAll((Collection<? extends String>) jo.toMap().get("result"));
            return ret;
        } catch (URISyntaxException | InterruptedException | IOException e) {
            System.out.println("Something went wrong when getting file names");
            return new HashSet<>();
        }
    }

    private int getIdFromImageName(String filename) {
        int startIndex = filename.lastIndexOf("_") + 1;
        int endIndex = filename.lastIndexOf(".");
        String numberStr = filename.substring(startIndex, endIndex);
        int number = Integer.parseInt(numberStr);
        return number;
    }

    public void transferMedia(Set<Integer> idsToAdd) {
        try {
            Set<String> imagesInAnki = getImageFileNames();
            File baseFolder = GlobalConfig.getImageFolder();
            for (final File file : Objects.requireNonNull(baseFolder.listFiles())) {
                String shortName = file.getName().length() > 50 ?
                        file.getName().substring(file.getName().length() - 50) : file.getName();
                String absoluteName = file.getAbsolutePath();
                if (!imagesInAnki.contains(shortName) && !file.isDirectory() && absoluteName.contains(pdfHash) && absoluteName.contains(".jpg")) {
                    if (file.getName().contains("_q_")) {
                        // Question image — always transfer
                    } else {
                        int id = getIdFromImageName(file.getName());
                        if (idsToAdd == null || !idsToAdd.contains(id))
                            continue;
                    }
                    String requestString = String.format("{\n" +
                            "    \"action\": \"storeMediaFile\",\n" +
                            "    \"version\": 6,\n" +
                            "    \"params\": {\n" +
                            "        \"filename\": \"%s\",\n" +
                            "        \"path\": \"%s\"\n" +
                            "    }\n" + "}", shortName, file.getAbsolutePath());
                    // taking only the last 50 as Anki can't handle the whole string

                    HttpRequest request = HttpRequest.newBuilder()
                            .uri(new URI(address))
                            .headers("Content-Type", "text/plain;charset=UTF-8")
                            .POST(HttpRequest.BodyPublishers.ofString(requestString))
                            .build();
                    client.send(request, HttpResponse.BodyHandlers.ofString());
                }
            }

        } catch (URISyntaxException | InterruptedException | IOException e) {
            throw new RuntimeException(e);
        }
    }

    public void transferSingleFile(File file) {
        try {
            String shortName = file.getName().length() > 50 ?
                    file.getName().substring(file.getName().length() - 50) : file.getName();

            String requestString = String.format("{\n" +
                    "    \"action\": \"storeMediaFile\",\n" +
                    "    \"version\": 6,\n" +
                    "    \"params\": {\n" +
                    "        \"filename\": \"%s\",\n" +
                    "        \"path\": \"%s\"\n" +
                    "    }\n" + "}", shortName, file.getAbsolutePath());

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(new URI(address))
                    .headers("Content-Type", "text/plain;charset=UTF-8")
                    .POST(HttpRequest.BodyPublishers.ofString(requestString))
                    .build();
            client.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (URISyntaxException | InterruptedException | IOException e) {
            throw new RuntimeException(e);
        }
    }

    public void createDeckIfAbsent(String deckName) {
        this.deckName = deckName;
        try {
            String requestString = "{\n" +
                    "    \"action\": \"createDeck\",\n" +
                    "    \"version\": 6,\n" +
                    "    \"params\": {\n" +
                    "        \"deck\": \"" + StringEscapeUtils.escapeJson(deckName) + "\"\n" +
                    "    }\n" +
                    "}";
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(new URI(address))
                    .headers("Content-Type", "text/plain;charset=UTF-8")
                    .POST(HttpRequest.BodyPublishers.ofString(requestString))
                    .build();

            HttpResponse<String> response =
                    client.send(request, HttpResponse.BodyHandlers.ofString());
            JSONObject jo = new JSONObject(response.body());
            if (jo.get("error").toString().equals("null")) {
                System.out.println("Deck already existed or was successfully newly created.");
            }
        } catch (URISyntaxException | IOException | InterruptedException e) {
            System.out.printf("There was a problem creating the deck %s if it was absent.\n", deckName);
            throw new RuntimeException(e);
        }
    }

    public boolean deckExists(String deckName) {
        try {
            String requestString = "{\n" +
                    "    \"action\": \"deckNames\",\n" +
                    "    \"version\": 6\n" +
                    "}";
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(new URI(address))
                    .headers("Content-Type", "text/plain;charset=UTF-8")
                    .POST(HttpRequest.BodyPublishers.ofString(requestString))
                    .build();

            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            JSONObject jo = new JSONObject(response.body());
            if (!jo.get("error").toString().equals("null") || jo.get("result").toString().equals("null"))
                return false;
            return Utils.JSONArrayContains((JSONArray) jo.get("result"), deckName);
        } catch (URISyntaxException | IOException | InterruptedException e) {
            return false;
        }
    }

    public boolean renameDeck(String oldName, String newName) {
        try {
            String requestString = String.format("{\n" +
                    "    \"action\": \"renameDeck\",\n" +
                    "    \"version\": 6,\n" +
                    "    \"params\": {\n" +
                    "        \"oldName\": \"%s\",\n" +
                    "        \"newName\": \"%s\"\n" +
                    "    }\n" +
                    "}", StringEscapeUtils.escapeJson(oldName), StringEscapeUtils.escapeJson(newName));
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(new URI(address))
                    .headers("Content-Type", "text/plain;charset=UTF-8")
                    .POST(HttpRequest.BodyPublishers.ofString(requestString))
                    .build();

            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            JSONObject jo = new JSONObject(response.body());
            if (!jo.get("error").toString().equals("null")) {
                System.out.printf("Could not rename deck %s to %s: %s\n", oldName, newName, jo.get("error"));
                return false;
            }
            this.deckName = newName;
            return true;
        } catch (URISyntaxException | IOException | InterruptedException e) {
            return false;
        }
    }

    public void createModelIfAbsent(String modelName) {
        this.modelName = modelName;
        try {
            String requestString = "{\n" +
                    "    \"action\": \"modelNames\",\n" +
                    "    \"version\": 6\n" +
                    "}";
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(new URI(address))
                    .headers("Content-Type", "text/plain;charset=UTF-8")
                    .POST(HttpRequest.BodyPublishers.ofString(requestString))
                    .build();

            HttpResponse<String> response =
                    client.send(request, HttpResponse.BodyHandlers.ofString());
            JSONObject jo = new JSONObject(response.body());

            if (jo.get("error").toString().equals("null") && !jo.get("result").toString().equals("null")) {
                boolean isDeckPresent = Utils.JSONArrayContains((JSONArray) jo.get("result"), modelName);
                if (isDeckPresent) {
                    System.out.printf("%s Model is already present. Not creating it.\n", modelName);
                    return;
                }
            } else {
                System.out.println("There was an error fetching the names of existing Models.");
                return;
            }

            String cssContent = StringEscapeUtils.escapeJson(Utils.readAndEscape("./src/main/resources/styling.css"));
            String frontContent = StringEscapeUtils.escapeJson(Utils.readAndEscape("./src/main/resources/frontside.html"));
            String backContent = StringEscapeUtils.escapeJson(Utils.readAndEscape("./src/main/resources/backside.html"));
            requestString = String.format(Utils.readAndEscape("./src/main/resources/createModelRequest.txt"),
                    modelName, cssContent, modelName, frontContent, backContent);

            // requestString = StringEscapeUtils.escapeJson(requestString);

            request = HttpRequest.newBuilder()
                    .uri(new URI(address))
                    .headers("Content-Type", "text/plain;charset=UTF-8")
                    .POST(HttpRequest.BodyPublishers.ofString(requestString))
                    .build();

            response = client.send(request, HttpResponse.BodyHandlers.ofString());
            jo = new JSONObject(response.body());
            if (jo.get("error").toString().equals("null")) {
                System.out.println("Deck already existed or was successfully newly created.");
            }

        } catch (URISyntaxException | IOException | InterruptedException e) {
            throw new RuntimeException(e);
        }
    }
}
