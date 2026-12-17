package com.ryadom.app.call;

import com.ryadom.app.App;
import com.ryadom.app.data.HelpRepository;
import com.ryadom.app.data.RepoError;
import com.ryadom.app.data.Snapshot;
import com.ryadom.app.model.HelpRequest;

import java.io.IOException;
import java.net.InetAddress;

/** Связывает принятую заявку с {@link CallSession}: голос через сервер, окончание разговора — через репозиторий. */
public final class RelayCall implements HelpRepository.Listener {

    public interface Callback {
        void onStarted();

        void onFailed(String message);
    }

    private final HelpRepository repo;
    private final String requestId;
    private final CallSession session = App.get().callSession();

    private RelayCall(HelpRepository repo, String requestId) {
        this.repo = repo;
        this.requestId = requestId;
    }

    /** Вызывать из главного потока, когда callState == ACTIVE. Колбэк — тоже в главном потоке. */
    public static void start(HelpRepository repo, HelpRequest r, boolean caller, Callback cb) {
        RelayCall call = new RelayCall(repo, r.id);
        new Thread(() -> {
            try {
                String host = repo.audioHost();
                InetAddress server = host == null ? null : InetAddress.getByName(host);
                call.session.startRelay(r, server, caller, call::onSessionEnded);
            } catch (IOException e) {
                call.endOnServer();
                String message = e.getMessage() == null ? com.ryadom.app.util.Lang.t("Не удалось начать звонок", "Чалууну баштоо мүмкүн болгон жок") : e.getMessage();
                App.runOnUi(() -> cb.onFailed(message));
                return;
            }
            repo.addListener(call);
            App.runOnUi(cb::onStarted);
        }, "relay-call").start();
    }

    @Override
    public void onSnapshot(Snapshot s) {
        if (!s.connected) {
            session.endByPeer(requestId, CallSession.EndReason.CONNECTION_LOST);
            repo.removeListener(this);
            return;
        }
        HelpRequest r = s.find(requestId);
        if (r == null || r.callState != HelpRequest.CallState.ACTIVE) {
            session.endByPeer(requestId, CallSession.EndReason.REMOTE_HANGUP);
            repo.removeListener(this);
        }
    }

    private void onSessionEnded(CallSession.EndReason reason) {
        repo.removeListener(this);
        if (reason != CallSession.EndReason.REMOTE_HANGUP) endOnServer();
    }

    private void endOnServer() {
        repo.endCall(requestId, new HelpRepository.Callback<Void>() {
            @Override
            public void onSuccess(Void result) {
            }

            @Override
            public void onError(RepoError error) {
                // Без связи звонок закроет сам сервер, когда участник пропадёт.
            }
        });
    }
}
