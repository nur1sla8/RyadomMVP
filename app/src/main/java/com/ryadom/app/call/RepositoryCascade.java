package com.ryadom.app.call;

import com.ryadom.app.App;
import com.ryadom.app.R;
import com.ryadom.app.data.HelpRepository;
import com.ryadom.app.data.NewRequest;
import com.ryadom.app.data.RepoError;
import com.ryadom.app.data.Snapshot;
import com.ryadom.app.model.GeoPoint;
import com.ryadom.app.model.HelpRequest;
import com.ryadom.app.model.HelpRequest.Attempt;
import com.ryadom.app.model.Volunteer;

import java.util.HashSet;
import java.util.Set;

/**
 * Срочный вызов через сервер. Очередь и 15 секунд ожидания ведёт сервер, здесь его состояние
 * переводится в события экрана. Один экземпляр — один вызов; работает в главном потоке.
 */
public final class RepositoryCascade implements CallCascade, HelpRepository.Listener {

    private final HelpRepository repo;
    private final Dispatcher.Listener listener;
    private final Set<String> announced = new HashSet<>();
    private final Set<String> finished = new HashSet<>();
    private NewRequest request;
    private boolean done;

    public RepositoryCascade(HelpRepository repo, Dispatcher.Listener listener) {
        this.repo = repo;
        this.listener = listener;
    }

    public void start(HelpRequest.Category category, String description, GeoPoint location) {
        request = NewRequest.urgent(category, description, location);
        listener.onSearching();
        repo.create(request, new HelpRepository.Callback<HelpRequest>() {
            @Override
            public void onSuccess(HelpRequest r) {
                if (!done) repo.addListener(RepositoryCascade.this);
            }

            @Override
            public void onError(RepoError error) {
                if (done) return;
                // Ответ мог потеряться уже после создания заявки: отменяем, чтобы волонтёрам не звонили впустую.
                if (error == RepoError.NETWORK) cancelOnServer();
                fail(error == RepoError.NETWORK ? R.string.server_unreachable : R.string.err_unknown);
            }
        });
    }

    /** Заявка на сервере: нужна, чтобы после «никто не ответил» отправить её в ленту. */
    public String requestId() {
        return request.id;
    }

    @Override
    public void cancel() {
        if (done) return;
        finish();
        cancelOnServer();
    }

    @Override
    public void onSnapshot(Snapshot s) {
        if (done) return;
        HelpRequest r = s.find(request.id);
        if (!s.connected) {
            cancelOnServer();
            fail(R.string.server_lost);
            return;
        }
        if (r == null) return;
        listener.onQueue(r.queue);

        for (int i = 0; i < r.attempts.size(); i++) {
            Attempt a = r.attempts.get(i);
            Volunteer v = Volunteer.real(a.volunteerId, a.volunteerName, 0, 0, null, 0);
            v.distanceM = a.distanceM;
            if (announced.add(a.id)) listener.onRinging(v, i, r.attempts.size() + r.candidatesLeft);
            Dispatcher.Outcome outcome = toOutcome(a.outcome);
            if (outcome != null && finished.add(a.id)) listener.onAttemptFinished(v, outcome);
        }

        switch (r.status) {
            case SEARCHING:
                break;
            case IN_PROGRESS:
                connect(r);
                break;
            case UNANSWERED:
                finish();
                listener.onExhausted(r.attempts.size());
                break;
            default:
                fail(R.string.err_call_cancelled);
        }
    }

    private void connect(HelpRequest r) {
        if (r.callState != HelpRequest.CallState.ACTIVE) {
            fail(R.string.end_remote);
            return;
        }
        finish();
        Volunteer v = Volunteer.real("", r.volunteerName, 0, 0, null, 0);
        v.distanceM = r.distanceM;
        RelayCall.start(repo, r, true, new RelayCall.Callback() {
            @Override
            public void onStarted() {
                listener.onConnected(v);
            }

            @Override
            public void onFailed(String message) {
                listener.onCallFailed(message);
            }
        });
    }

    private void finish() {
        done = true;
        repo.removeListener(this);
    }

    private void fail(int text) {
        finish();
        listener.onCallFailed(androidx.core.content.ContextCompat.getContextForLanguage(App.get()).getString(text));
    }

    private void cancelOnServer() {
        // Запросы идут по очереди, поэтому отмена не обгонит создание, даже если оно ещё в пути.
        repo.cancel(request.id, new HelpRepository.Callback<HelpRequest>() {
            @Override
            public void onSuccess(HelpRequest r) {
            }

            @Override
            public void onError(RepoError error) {
                // Без связи заявку через 15 секунд отменит сам сервер.
            }
        });
    }

    private static Dispatcher.Outcome toOutcome(Attempt.Outcome o) {
        switch (o) {
            case DECLINED:
                return Dispatcher.Outcome.DECLINED;
            case NO_ANSWER:
                return Dispatcher.Outcome.NO_ANSWER;
            case UNREACHABLE:
                return Dispatcher.Outcome.UNREACHABLE;
            default:
                return null;
        }
    }
}
