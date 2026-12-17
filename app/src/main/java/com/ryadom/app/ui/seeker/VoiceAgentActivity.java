package com.ryadom.app.ui.seeker;

import android.Manifest;
import android.content.Intent;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;

import com.ryadom.app.App;
import com.ryadom.app.R;
import com.ryadom.app.data.HelpRepository;
import com.ryadom.app.data.NewRequest;
import com.ryadom.app.data.RepoError;
import com.ryadom.app.databinding.ActivityVoiceAgentBinding;
import com.ryadom.app.location.LocationProvider;
import com.ryadom.app.model.HelpRequest;
import com.ryadom.app.model.HelpRequest.Category;
import com.ryadom.app.model.User;
import com.ryadom.app.ui.Ui;
import com.ryadom.app.util.Haptics;
import com.ryadom.app.util.When;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Заявка голосом, без клавиатуры: фраза → разбор → обязательная проверка → отправка.
 * Разбирают правила (работают всегда), а если на сервере включён ИИ, его ответ уточняет их.
 * Если {@link VoiceConfidence} низкая, экран говорит, что именно проверить.
 */
public class VoiceAgentActivity extends AppCompatActivity implements RecognitionListener {

    private ActivityVoiceAgentBinding b;
    private SpeechRecognizer recognizer;
    private boolean listening;
    private VoiceRequestParser.Result result;
    private NewRequest draft;
    /** Номер фразы: запоздавший ответ ИИ на прошлую фразу не должен заменить новую. */
    private int attempt;

    private final ActivityResultLauncher<String> micPermission = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(), granted -> {
                if (granted) {
                    listen();
                } else {
                    showProblem(R.string.voice_err_mic);
                    Ui.show(b.btnSettings, true);
                }
            });

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        b = ActivityVoiceAgentBinding.inflate(getLayoutInflater());
        setContentView(b.getRoot());
        App.get().repository().connect(User.Role.REQUESTER);
        b.heard.setText(R.string.voice_example);
        b.toolbar.setNavigationOnClickListener(v -> finish());
        b.btnMic.setOnClickListener(v -> {
            if (listening) recognizer.stopListening();
            else listen();
        });
        b.btnAgain.setOnClickListener(v -> listen());
        b.btnConfirm.setOnClickListener(v -> confirm());
        b.btnSettings.setOnClickListener(v -> Ui.openAppSettings(this));
        b.btnManual.setOnClickListener(v -> {
            startActivity(CreateScheduledRequestActivity.prefilled(this,
                    result == null ? new VoiceRequestParser.Result() : result));
            finish();
        });
    }

    // ---------- Речь ----------

    private void listen() {
        if (!Ui.hasMic(this)) {
            micPermission.launch(Manifest.permission.RECORD_AUDIO);
            return;
        }
        if (App.get().callSession().isActive()) {
            showProblem(R.string.voice_err_busy);
            return;
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            showProblem(R.string.voice_err_unavailable);
            return;
        }
        attempt++;
        result = null;
        draft = null;
        Ui.show(b.btnSettings, false);
        Ui.show(b.previewPanel, false);
        Ui.show(b.listenPanel, true);
        b.prompt.setText(R.string.voice_listening);
        b.heard.setText(R.string.voice_example);
        setListening(true);

        // Новый объект на каждую фразу: после ошибки старый у части телефонов остаётся «занят».
        destroyRecognizer();
        recognizer = SpeechRecognizer.createSpeechRecognizer(this);
        recognizer.setRecognitionListener(this);
        recognizer.startListening(new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2500L)
                .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, getPackageName()));
    }

    private void setListening(boolean on) {
        listening = on;
        b.btnMic.setEnabled(true);
        b.btnMic.setText(on ? R.string.voice_stop : R.string.voice_start);
        if (!on) b.level.setProgressCompat(0, false);
    }

    private void showProblem(int text) {
        setListening(false);
        Ui.show(b.previewPanel, false);
        Ui.show(b.listenPanel, true);
        b.prompt.setText(text);
        b.heard.setText(R.string.voice_example);
    }

    @Override
    public void onReadyForSpeech(Bundle params) {
        Haptics.tick(this); // можно говорить, не глядя на экран
    }

    @Override
    public void onRmsChanged(float db) {
        if (listening) b.level.setProgressCompat(Math.max(0, Math.min(100, Math.round(db * 10))), true);
    }

    @Override
    public void onPartialResults(Bundle partial) {
        String text = best(partial);
        if (listening && !text.isEmpty()) b.heard.setText(text);
    }

    @Override
    public void onEndOfSpeech() {
        b.btnMic.setEnabled(false);
        b.prompt.setText(R.string.voice_thinking);
    }

    @Override
    public void onResults(Bundle results) {
        setListening(false);
        String phrase = best(results);
        if (phrase.isEmpty()) showProblem(R.string.voice_err_no_match);
        else understand(phrase, score(results));
    }

    @Override
    public void onError(int error) {
        switch (error) {
            case SpeechRecognizer.ERROR_NO_MATCH:
            case SpeechRecognizer.ERROR_SPEECH_TIMEOUT:
                showProblem(R.string.voice_err_no_match);
                break;
            case SpeechRecognizer.ERROR_NETWORK:
            case SpeechRecognizer.ERROR_NETWORK_TIMEOUT:
            case SpeechRecognizer.ERROR_SERVER:
                showProblem(R.string.voice_err_network);
                break;
            case SpeechRecognizer.ERROR_RECOGNIZER_BUSY:
            case SpeechRecognizer.ERROR_AUDIO:
                showProblem(R.string.voice_err_busy);
                break;
            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                showProblem(R.string.voice_err_mic);
                Ui.show(b.btnSettings, true);
                break;
            case SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED:
            case SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE:
                showProblem(R.string.voice_err_language);
                break;
            default:
                showProblem(R.string.voice_err_other);
        }
    }

    @Override
    public void onBeginningOfSpeech() {
    }

    @Override
    public void onBufferReceived(byte[] buffer) {
    }

    @Override
    public void onEvent(int type, Bundle params) {
    }

    private static String best(Bundle bundle) {
        List<String> list = bundle.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        return list == null || list.isEmpty() || list.get(0) == null ? "" : list.get(0).trim();
    }

    // ---------- Разбор ----------

    /** Уверенность службы распознавания в первом варианте; -1 — не сообщает. */
    private static float score(Bundle bundle) {
        float[] scores = bundle.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES);
        return scores == null || scores.length == 0 ? -1 : scores[0];
    }

    private void understand(String phrase, float score) {
        b.heard.setText(getString(R.string.voice_heard, phrase));
        VoiceRequestParser.Result rules =
                VoiceRequestParser.parse(phrase, System.currentTimeMillis(), TimeZone.getDefault());
        rules.confidence.heard(score);
        if (!App.get().hasServer()) {
            preview(rules);
            return;
        }
        b.btnMic.setEnabled(false);
        b.prompt.setText(R.string.voice_thinking);
        int current = attempt;
        String now = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm, EEEE", new Locale("ru")).format(new Date());
        App.get().repository().interpret(phrase, now, new HelpRepository.Callback<JSONObject>() {
            @Override
            public void onSuccess(JSONObject ai) {
                if (current == attempt && !isDestroyed()) preview(VoiceConfidence.merge(rules, ai,
                        System.currentTimeMillis(), TimeZone.getDefault()));
            }

            @Override
            public void onError(RepoError error) {
                if (current == attempt && !isDestroyed()) preview(rules);
            }
        });
    }

    // ---------- Проверка и отправка ----------

    private void preview(VoiceRequestParser.Result r) {
        result = r;
        draft = null;
        setListening(false);
        Haptics.confirm(this);
        Ui.show(b.listenPanel, false);
        Ui.show(b.previewPanel, true);
        b.previewCategory.setText(Ui.categoryLabel(category()));
        b.previewWhen.setText(r.urgent ? getString(R.string.voice_now)
                : r.when == 0 ? getString(R.string.voice_when_unknown) : When.format(this, r.when));
        b.previewDescription.setText(r.description.isEmpty()
                ? getString(R.string.voice_no_description) : r.description);
        boolean ready = r.urgent || r.when > 0;
        b.btnConfirm.setEnabled(ready);
        String warning = ready ? warning(r.confidence)
                : getString(r.past ? R.string.voice_need_past : R.string.voice_need_when);
        Ui.show(b.previewProblem, !warning.isEmpty());
        b.previewProblem.setText(warning);
    }

    /** Что перепроверить перед отправкой; пусто — разбор уверенный. */
    private String warning(VoiceConfidence c) {
        List<String> lines = new ArrayList<>();
        if (c.checks().contains(VoiceConfidence.Check.SPEECH)) lines.add(getString(R.string.check_speech));
        if (c.checks().contains(VoiceConfidence.Check.CATEGORY)) lines.add(getString(R.string.check_category));
        if (c.checks().contains(VoiceConfidence.Check.TIME)) lines.add(getString(R.string.check_time));
        if (!lines.isEmpty() && DispatchQueueView.isDebugBuild(this)) {
            lines.add(getString(R.string.check_confidence, c.total()));
        }
        return String.join("\n", lines);
    }

    private Category category() {
        return result.category == null ? Category.OTHER : result.category;
    }

    private void confirm() {
        if (result.urgent) {
            startActivity(UrgentCallActivity.intent(this, category(), result.description));
            finish();
            return;
        }
        if (result.when <= System.currentTimeMillis()) {
            result.when = 0;
            result.past = true;
            preview(result);
            return;
        }
        b.btnConfirm.setEnabled(false);
        b.btnAgain.setEnabled(false);
        Ui.show(b.previewProblem, false);
        LocationProvider.getCurrent(this, point -> {
            if (draft == null) {
                draft = NewRequest.planned(category(), result.description, result.when,
                        CreateScheduledRequestActivity.DURATION_MIN, point);
            }
            App.get().repository().create(draft, new HelpRepository.Callback<HelpRequest>() {
                @Override
                public void onSuccess(HelpRequest r) {
                    CreateScheduledRequestActivity.showSent(VoiceAgentActivity.this, r);
                }

                @Override
                public void onError(RepoError error) {
                    if (isDestroyed()) return;
                    b.btnConfirm.setEnabled(true);
                    b.btnAgain.setEnabled(true);
                    b.previewProblem.setText(Ui.errorText(error));
                    Ui.show(b.previewProblem, true);
                }
            });
        });
    }

    private void destroyRecognizer() {
        if (recognizer != null) recognizer.destroy();
        recognizer = null;
    }

    @Override
    protected void onStop() {
        // Ушли с экрана — микрофон отпускаем сразу.
        if (listening) showProblem(R.string.voice_prompt);
        destroyRecognizer();
        super.onStop();
    }
}
