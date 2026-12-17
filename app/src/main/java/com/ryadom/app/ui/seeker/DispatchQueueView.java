package com.ryadom.app.ui.seeker;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.ryadom.app.App;
import com.ryadom.app.R;
import com.ryadom.app.dispatch.CandidateRanker;
import com.ryadom.app.dispatch.QueueEntry;
import com.ryadom.app.ui.Ui;
import com.ryadom.app.util.Geo;

import java.util.Collections;
import java.util.List;

/**
 * Показывает очередь диспетчера в уже существующем списке экрана, разметку не меняет.
 * Баллы нужны для показа и отладки: в отладочной сборке раскрыты, нажатие на заголовок их скрывает.
 */
final class DispatchQueueView {

    private final Context ctx;
    private final TextView label;
    private final LinearLayout list;
    private List<QueueEntry> queue = Collections.emptyList();
    private boolean details;
    private String shown = "";

    DispatchQueueView(Context ctx, TextView label, LinearLayout list) {
        this.ctx = ctx;
        this.label = label;
        this.list = list;
        details = isDebugBuild(ctx);
        boolean demo = !App.get().hasServer() && !App.get().isDirect();
        label.setText(demo ? R.string.queue_title_demo : R.string.queue_title);
        label.setContentDescription(ctx.getString(R.string.queue_toggle_cd, label.getText()));
        label.setMinHeight(Math.round(48 * ctx.getResources().getDisplayMetrics().density));
        label.setGravity(android.view.Gravity.CENTER_VERTICAL);
        label.setOnClickListener(v -> {
            details = !details;
            render();
        });
        show(Collections.emptyList());
    }

    static boolean isDebugBuild(Context ctx) {
        return (ctx.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
    }

    void show(List<QueueEntry> entries) {
        queue = entries;
        render();
    }

    private void render() {
        StringBuilder all = new StringBuilder();
        String[] rows = new String[queue.size()];
        for (int i = 0; i < rows.length; i++) {
            rows[i] = row(i + 1, queue.get(i));
            all.append(rows[i]).append('\n').append(queue.get(i).state).append('\n');
        }
        // Состояние приходит раз в секунду: без проверки TalkBack терял бы место в списке.
        if (all.toString().equals(shown) && list.getChildCount() == rows.length) return;
        shown = all.toString();
        Ui.show(label, rows.length > 0);
        Ui.show(list, rows.length > 0);
        list.removeAllViews();
        int pad = Math.round(10 * ctx.getResources().getDisplayMetrics().density);
        for (int i = 0; i < rows.length; i++) {
            TextView tv = new TextView(ctx);
            tv.setTextAppearance(R.style.Text_Body);
            if (queue.get(i).state == QueueEntry.State.RINGING) tv.setTypeface(tv.getTypeface(), android.graphics.Typeface.BOLD);
            tv.setText(rows[i]);
            tv.setPadding(0, pad, 0, pad);
            list.addView(tv);
        }
    }

    private String row(int place, QueueEntry e) {
        CandidateRanker.Ranked r = e.ranked;
        CandidateRanker.Candidate c = r.candidate;
        String text = ctx.getString(R.string.queue_row, place, c.name, ctx.getString(stateText(e)));
        if (!details) return text;
        return text + "\n" + ctx.getString(R.string.queue_facts, c.helped, c.helpedInCategory,
                Geo.formatDistance(c.distanceM))
                + "\n" + ctx.getString(R.string.queue_score, Math.round(r.score()), Math.round(r.experience),
                Math.round(r.distance), Math.round(r.category));
    }

    private static int stateText(QueueEntry e) {
        switch (e.state) {
            case WAITING:
                return e.ranked.candidate.busy ? R.string.queue_waiting_busy : R.string.queue_waiting;
            case RINGING:
                return R.string.queue_ringing;
            case ACCEPTED:
                return R.string.queue_accepted;
            case DECLINED:
                return R.string.outcome_declined;
            case NO_ANSWER:
                return R.string.outcome_no_answer;
            case BUSY:
                return R.string.outcome_busy;
            case UNREACHABLE:
                return R.string.outcome_unreachable;
            default:
                return R.string.queue_cancelled;
        }
    }
}
