package fso.decor;

import javax.swing.SwingUtilities;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * One request to DeepSeek running in the background. Whoever currently waits for it registers handlers: first the
 * card dialog, and then, if the dialog is confirmed before the answer arrives, {@link DelegatedCards}. Handlers may
 * leave the outcome unclaimed by returning false, in which case it is kept for the next ones.
 * Apart from the request itself, everything happens on the EDT.
 */
class DeepSeekJob {
    interface Handler<T> {
        boolean handle(T value);
    }

    private static final ExecutorService POOL = Executors.newFixedThreadPool(4, r -> {
        Thread thread = new Thread(r, "deepseek");
        thread.setDaemon(true);
        return thread;
    });

    private final List<Pair<String, String>> drafts;
    private final Future<?> future;
    private Handler<List<Pair<String, String>>> onCards;
    private Handler<String> onError;
    private List<Pair<String, String>> cards;
    private String error;
    private boolean finished = false;  // the outcome was claimed, or the job was cancelled

    /** @param drafts what the user had typed; kept so that nothing typed is lost whatever DeepSeek returns */
    DeepSeekJob(List<Pair<String, String>> drafts, Callable<List<Pair<String, String>>> request) {
        this.drafts = drafts;
        future = POOL.submit(() -> {
            List<Pair<String, String>> result = null;
            String failure = null;
            try {
                result = merge(request.call(), drafts);
            } catch (Throwable e) {
                failure = e.getMessage() == null ? e.toString() : e.getMessage();
            }
            List<Pair<String, String>> finalResult = result;
            String finalFailure = failure;
            SwingUtilities.invokeLater(() -> {
                cards = finalResult;
                error = finalFailure;
                deliver();
            });
        });
    }

    /** DeepSeek answers drafts in order; drafts it left out stay as they were typed. */
    static List<Pair<String, String>> merge(List<Pair<String, String>> written, List<Pair<String, String>> drafts) {
        List<Pair<String, String>> ret = new ArrayList<>(written);
        for (int i = written.size(); i < drafts.size(); i++)
            ret.add(drafts.get(i));
        return ret;
    }

    List<Pair<String, String>> getDrafts() {
        return drafts;
    }

    void setHandlers(Handler<List<Pair<String, String>>> onCards, Handler<String> onError) {
        this.onCards = onCards;
        this.onError = onError;
        deliver();
    }

    void cancel() {
        finished = true;
        future.cancel(true);
    }

    private void deliver() {
        if (finished)
            return;
        if (cards != null && onCards != null)
            finished = onCards.handle(cards);
        else if (error != null && onError != null)
            finished = onError.handle(error);
    }
}
