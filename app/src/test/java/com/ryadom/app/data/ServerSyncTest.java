package com.ryadom.app.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.ryadom.app.model.GeoPoint;
import com.ryadom.app.model.HelpRequest;
import com.ryadom.app.model.HelpRequest.CallState;
import com.ryadom.app.model.HelpRequest.Category;
import com.ryadom.app.model.HelpRequest.Status;
import com.ryadom.app.model.User;

import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;

import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

/**
 * Два-три «телефона» через настоящий сервер. Без переменной RYADOM_SERVER пропускается. Запуск:
 * RYADOM_SERVER=http://127.0.0.1:8080 ./gradlew testDebugUnitTest
 */
public class ServerSyncTest {

    private String server;

    @Before
    public void needsServer() {
        server = System.getenv("RYADOM_SERVER");
        Assume.assumeTrue("Сервер не указан", server != null && !server.isEmpty());
    }

    private static final class MemoryAccounts implements AccountStore {
        final Map<User.Role, User> users = new EnumMap<>(User.Role.class);
        final Map<User.Role, String> tokens = new EnumMap<>(User.Role.class);

        @Override
        public User profile(User.Role role) {
            return users.get(role);
        }

        @Override
        public void saveProfile(User user) {
            users.put(user.role, user);
        }

        @Override
        public String token(User.Role role) {
            return tokens.get(role);
        }

        @Override
        public void saveToken(User.Role role, String token) {
            tokens.put(role, token);
        }
    }

    private SyncRepository phone(User.Role role, String name, double lat) {
        MemoryAccounts accounts = new MemoryAccounts();
        User user = new User(role, name);
        user.trustedName = "Мать";
        accounts.saveProfile(user);
        accounts.saveToken(role, "stale-token"); // сервер его не знает: проверяем и повторную регистрацию
        SyncRepository repo = SyncRepository.remote(server, accounts, Runnable::run);
        repo.updateLocation(new GeoPoint(lat, 76.9, GeoPoint.Source.GPS, 5));
        repo.connect(role);
        repo.setOnline(role == User.Role.VOLUNTEER);
        return repo;
    }

    private static Snapshot await(SyncRepository repo, Predicate<Snapshot> condition) throws Exception {
        long deadline = System.currentTimeMillis() + 5_000;
        while (!condition.test(repo.snapshot())) {
            assertTrue("Состояние не пришло за 5 секунд", System.currentTimeMillis() < deadline);
            Thread.sleep(50);
        }
        return repo.snapshot();
    }

    private static final class Result<T> extends CompletableFuture<T> implements HelpRepository.Callback<T> {
        @Override
        public void onSuccess(T result) {
            complete(result);
        }

        @Override
        public void onError(RepoError error) {
            completeExceptionally(new IllegalStateException(error.name()));
        }

        T value() throws Exception {
            return get(5, TimeUnit.SECONDS);
        }

        String error() throws Exception {
            try {
                return "успех: " + value();
            } catch (ExecutionException e) {
                return e.getCause().getMessage();
            }
        }
    }

    @Test
    public void urgentCallCascadesAndConnects() throws Exception {
        SyncRepository near = phone(User.Role.VOLUNTEER, "Ближний", 10.001);
        SyncRepository far = phone(User.Role.VOLUNTEER, "Дальний", 10.02);
        SyncRepository human = phone(User.Role.REQUESTER, "Анна", 10.0);
        await(near, s -> s.connected);
        await(far, s -> s.connected);

        Result<HelpRequest> created = new Result<>();
        human.create(NewRequest.urgent(Category.ESCORT, "Сопроводить",
                new GeoPoint(10.0, 76.9, GeoPoint.Source.GPS, 5)), created);
        String id = created.value().id;

        String offer = await(near, s -> s.offer != null).offer.id;
        near.declineOffer(offer, new Result<>());
        Result<HelpRequest> accepted = new Result<>();
        far.acceptOffer(await(far, s -> s.offer != null).offer.id, accepted);
        HelpRequest atVolunteer = accepted.value();
        HelpRequest atHuman = await(human, s -> s.find(id).callState == CallState.ACTIVE).find(id);
        assertEquals(atVolunteer.roomId, atHuman.roomId);
        assertFalse(atVolunteer.audioKey.equals(atHuman.audioKey));
        assertTrue(atHuman.audioPort > 0);

        far.endCall(id, new Result<>());
        assertEquals(Status.IN_PROGRESS, await(human, s -> s.find(id).callState == CallState.ENDED).find(id).status);
        for (SyncRepository r : new SyncRepository[]{near, far}) r.disconnect(User.Role.VOLUNTEER);
        human.disconnect(User.Role.REQUESTER);
    }

    @Test
    public void plannedRequestFromFeedToConfirmedCode() throws Exception {
        SyncRepository human = phone(User.Role.REQUESTER, "Борис", 20.0);
        SyncRepository first = phone(User.Role.VOLUNTEER, "Первый", 20.0);
        SyncRepository second = phone(User.Role.VOLUNTEER, "Второй", 20.0);
        Result<HelpRequest> created = new Result<>();
        human.create(NewRequest.planned(Category.GROCERIES, "Хлеб", System.currentTimeMillis() + 86_400_000, 90,
                new GeoPoint(20.0, 76.9, GeoPoint.Source.GPS, 5)), created);
        String id = created.value().id;
        await(second, s -> s.feed.stream().anyMatch(r -> r.id.equals(id)));

        Result<HelpRequest> taken = new Result<>();
        first.take(id, taken);
        assertEquals("", taken.value().code);
        assertEquals("Мать", taken.value().trustedName);
        Result<HelpRequest> late = new Result<>();
        second.take(id, late);
        assertEquals("ALREADY_TAKEN", late.error());

        assertEquals("", await(human, s -> s.find(id).isActive()).find(id).code);
        Result<HelpRequest> finished = new Result<>();
        first.finish(id, finished);
        assertEquals(Status.AWAITING_CODE, finished.value().status);
        String code = await(human, s -> !s.find(id).code.isEmpty()).find(id).code;
        Result<HelpRequest> wrong = new Result<>();
        first.confirm(id, code.equals("0000") ? "1111" : "0000", wrong);
        assertEquals("WRONG_CODE", wrong.error());
        Result<HelpRequest> confirmed = new Result<>();
        first.confirm(id, code, confirmed);
        assertEquals(Status.COMPLETED, confirmed.value().status);
        assertEquals(90, first.snapshot().stats.minutes);
        await(human, s -> s.find(id).status == Status.COMPLETED);
        for (SyncRepository r : new SyncRepository[]{first, second}) r.disconnect(User.Role.VOLUNTEER);
        human.disconnect(User.Role.REQUESTER);
    }
}
