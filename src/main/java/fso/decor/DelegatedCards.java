package fso.decor;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;

/** The cards of one book that were confirmed before DeepSeek had finished writing them. EDT only. */
class DelegatedCards {
    static class Entry {
        final CardRegion region;
        private DeepSeekJob job;
        private String error;  // null while DeepSeek is still writing

        private Entry(CardRegion region) {
            this.region = region;
        }

        String getError() {
            return error;
        }

        List<Pair<String, String>> getDrafts() {
            return job.getDrafts();
        }
    }

    private final List<Entry> entries = new ArrayList<>();
    private final BiConsumer<CardRegion, List<Pair<String, String>>> cardCreator;
    private Runnable changeListener = () -> {};

    DelegatedCards(BiConsumer<CardRegion, List<Pair<String, String>>> cardCreator) {
        this.cardCreator = cardCreator;
    }

    void setChangeListener(Runnable listener) {
        changeListener = listener;
    }

    /** Creates the cards as soon as the job is done. */
    void add(CardRegion region, DeepSeekJob job) {
        Entry entry = new Entry(region);
        entries.add(entry);
        watch(entry, job);
    }

    void retry(Entry entry) {
        watch(entry, entry.region.askDeepSeek(entry.getDrafts()));
    }

    private void watch(Entry entry, DeepSeekJob job) {
        entry.job = job;
        entry.error = null;
        job.setHandlers(cards -> {
            entries.remove(entry);
            cardCreator.accept(entry.region, cards);
            changeListener.run();
            return true;
        }, error -> {
            entry.error = error;
            changeListener.run();
            return true;
        });
        changeListener.run();
    }

    void remove(Entry entry) {
        entry.job.cancel();
        entries.remove(entry);
        changeListener.run();
    }

    void cancelAll() {
        for (Entry entry : new ArrayList<>(entries))
            remove(entry);
    }

    int size() {
        return entries.size();
    }

    List<Entry> getFailed() {
        List<Entry> failed = new ArrayList<>();
        for (Entry entry : entries) {
            if (entry.error != null)
                failed.add(entry);
        }
        return failed;
    }
}
