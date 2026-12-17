package com.ryadom.app.call;

import android.content.Context;

import androidx.core.content.ContextCompat;

import com.ryadom.app.App;
import com.ryadom.app.Config;
import com.ryadom.app.R;
import com.ryadom.app.data.HelpRepository;
import com.ryadom.app.data.RepoError;
import com.ryadom.app.data.Snapshot;
import com.ryadom.app.model.GeoPoint;
import com.ryadom.app.model.HelpRequest;
import com.ryadom.app.model.User;
import com.ryadom.app.ui.Ui;
import com.ryadom.app.util.When;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Входящие вызовы через сервер: следит за Snapshot.offer. Работает в главном потоке. */
public final class RepositoryIncomingCalls implements IncomingCalls, HelpRepository.Listener {

    private static final class ServerCall extends IncomingCall {
        final String offerId;

        ServerCall(Context ctx, Snapshot.Offer o) {
            super(o.request.requesterName,
                    what(ctx, o.request),
                    o.request.requesterNeeds,
                    o.request.distanceM, o.request.locationTest,
                    System.currentTimeMillis() - (Config.RING_TIMEOUT_MS - o.leftMs));
            offerId = o.id;
            planned = o.request.type == HelpRequest.Type.PLANNED;
        }

        /** У плановой заявки первым идёт время: иначе волонтёр решит, что помощь нужна сейчас. */
        private static String what(Context app, HelpRequest r) {
            Context ctx = ContextCompat.getContextForLanguage(app);
            String text = r.description.isEmpty() ? ctx.getString(Ui.categoryLabel(r.category)) : r.description;
            return r.scheduledAt > 0
                    ? ctx.getString(R.string.incoming_planned, When.format(ctx, r.scheduledAt), text) : text;
        }
    }

    private final Context ctx;
    private final HelpRepository repo;
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private boolean running;
    private boolean wasConnected;
    private ServerCall pending;
    /** На этот вызов уже ответили: снимок, полученный до ответа, не должен показать его снова. */
    private String answeredId = "";

    public RepositoryIncomingCalls(Context ctx, HelpRepository repo) {
        this.ctx = ctx;
        this.repo = repo;
    }

    @Override
    public void addListener(Listener l) {
        if (!listeners.contains(l)) listeners.add(l);
    }

    @Override
    public void removeListener(Listener l) {
        listeners.remove(l);
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public IncomingCall pending() {
        return pending;
    }

    @Override
    public void start(String deviceId, String name, GeoPoint location) {
        repo.connect(User.Role.VOLUNTEER);
        repo.updateLocation(location);
        repo.setOnline(true);
        if (running) return;
        running = true;
        wasConnected = true;
        repo.addListener(this);
    }

    @Override
    public void stop() {
        if (!running) return;
        running = false;
        repo.removeListener(this);
        if (pending != null) decline(pending);
        repo.setOnline(false);
    }

    @Override
    public void onSnapshot(Snapshot s) {
        if (!s.connected) {
            // EMPTY означает «ещё подключаемся», это не обрыв связи.
            if (s != Snapshot.EMPTY && wasConnected) {
                wasConnected = false;
                for (Listener l : listeners) l.onError(ContextCompat.getContextForLanguage(ctx).getString(R.string.server_lost));
            }
            return;
        }
        wasConnected = true;
        Snapshot.Offer offer = s.offer;
        if (pending != null && (offer == null || !offer.id.equals(pending.offerId))) {
            ServerCall gone = pending;
            pending = null;
            for (Listener l : listeners) l.onIncomingCancelled(gone);
        }
        if (offer != null && pending == null && !offer.id.equals(answeredId)
                && !App.get().callSession().isActive()) {
            pending = new ServerCall(ctx, offer);
            for (Listener l : listeners) l.onIncoming(pending);
        }
    }

    @Override
    public void accept(IncomingCall c) {
        if (pending != c) return;
        ServerCall call = take();
        repo.acceptOffer(call.offerId, new HelpRepository.Callback<HelpRequest>() {
            @Override
            public void onSuccess(HelpRequest r) {
                if (r.type == HelpRequest.Type.PLANNED) {
                    call.takenRequestId = r.id;
                    for (Listener l : listeners) l.onAccepted(call);
                    return;
                }
                RelayCall.start(repo, r, false, new RelayCall.Callback() {
                    @Override
                    public void onStarted() {
                        for (Listener l : listeners) l.onAccepted(call);
                    }

                    @Override
                    public void onFailed(String message) {
                        for (Listener l : listeners) l.onError(message);
                    }
                });
            }

            @Override
            public void onError(RepoError error) {
                int text = error == RepoError.OFFER_GONE ? R.string.incoming_cancelled : R.string.server_lost;
                for (Listener l : listeners) l.onError(ContextCompat.getContextForLanguage(ctx).getString(text));
            }
        });
    }

    @Override
    public void decline(IncomingCall c) {
        if (pending != c) return;
        repo.declineOffer(take().offerId, new HelpRepository.Callback<Void>() {
            @Override
            public void onSuccess(Void result) {
            }

            @Override
            public void onError(RepoError error) {
                // Отказ не дошёл — сервер сам перейдёт к следующему по истечении 15 секунд.
            }
        });
    }

    private ServerCall take() {
        ServerCall call = pending;
        pending = null;
        answeredId = call.offerId;
        return call;
    }
}
