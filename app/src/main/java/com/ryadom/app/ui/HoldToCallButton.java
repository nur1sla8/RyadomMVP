package com.ryadom.app.ui;

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import androidx.core.content.ContextCompat;

import com.ryadom.app.Config;
import com.ryadom.app.R;
import com.ryadom.app.util.Haptics;

/**
 * Крупная кнопка вызова с защитой от случайного нажатия:
 * нужно удерживать {@link Config#HOLD_TO_CALL_MS}, прогресс рисуется кольцом, вибро в начале и при срабатывании.
 * Для TalkBack/клавиатуры срабатывает сразу по click — это уже осознанное действие.
 */
public class HoldToCallButton extends View {

    public interface Listener {
        void onTrigger();

        /** Отпустили раньше времени — можно показать подсказку. */
        void onReleasedTooEarly();
    }

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint progressPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float textSize;
    private final RectF arcRect = new RectF();

    private final int colorFill;
    private final int colorPressed;
    private final int colorDisabled;
    private final float ringWidth;

    private String line1;
    private String line2;
    private float progress;
    private boolean pressed;
    private boolean triggered;
    private long pressedAt;
    private ValueAnimator animator;
    private Listener listener;

    public HoldToCallButton(Context context) {
        this(context, null);
    }

    public HoldToCallButton(Context context, AttributeSet attrs) {
        super(context, attrs);
        colorFill = ContextCompat.getColor(context, R.color.alert);
        colorPressed = ContextCompat.getColor(context, R.color.alert_pressed);
        colorDisabled = ContextCompat.getColor(context, R.color.disabled);
        float density = getResources().getDisplayMetrics().density;
        float scaled = getResources().getDisplayMetrics().scaledDensity;
        ringWidth = 10 * density;

        trackPaint.setStyle(Paint.Style.STROKE);
        trackPaint.setStrokeWidth(ringWidth);
        trackPaint.setColor(ContextCompat.getColor(context, R.color.alert_soft));

        progressPaint.setStyle(Paint.Style.STROKE);
        progressPaint.setStrokeWidth(ringWidth);
        progressPaint.setStrokeCap(Paint.Cap.ROUND);
        progressPaint.setColor(ContextCompat.getColor(context, R.color.ink));

        textPaint.setColor(ContextCompat.getColor(context, R.color.surface));
        textPaint.setTextAlign(Paint.Align.CENTER);
        textSize = 26 * scaled;
        textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));

        line1 = context.getString(R.string.hold_line1);
        line2 = context.getString(R.string.hold_line2);

        setClickable(true);
        setFocusable(true);
    }

    public void setListener(Listener l) {
        this.listener = l;
    }

    @Override
    public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        if (!enabled) resetProgress(false);
        invalidate();
    }

    /** При крупном системном шрифте подпись не должна выходить за круг. */
    private void fitText() {
        textPaint.setTextSize(textSize);
        float widest = Math.max(textPaint.measureText(line1), textPaint.measureText(line2));
        float room = Math.min(getWidth(), getHeight()) * 0.66f;
        if (widest > room) textPaint.setTextSize(textSize * room / widest);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float cx = getWidth() / 2f;
        float cy = getHeight() / 2f;
        float outer = Math.min(cx, cy) - ringWidth / 2f;
        float inner = outer - ringWidth * 1.6f;

        canvas.drawCircle(cx, cy, outer, trackPaint);
        if (progress > 0) {
            arcRect.set(cx - outer, cy - outer, cx + outer, cy + outer);
            canvas.drawArc(arcRect, -90, 360 * progress, false, progressPaint);
        }

        fillPaint.setColor(!isEnabled() ? colorDisabled : (pressed ? colorPressed : colorFill));
        canvas.drawCircle(cx, cy, inner, fillPaint);

        fitText();
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float lineH = fm.descent - fm.ascent;
        canvas.drawText(line1, cx, cy - lineH * 0.1f, textPaint);
        canvas.drawText(line2, cx, cy + lineH * 0.9f, textPaint);
    }

    @SuppressLint("ClickableViewAccessibility") // доступный путь — performClick(), см. ниже
    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!isEnabled()) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                startHold();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!isInside(e.getX(), e.getY())) cancelHold(true);
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                cancelHold(e.getActionMasked() == MotionEvent.ACTION_UP);
                return true;
            default:
                return super.onTouchEvent(e);
        }
    }

    /** TalkBack (двойное касание) и клавиатура — вызов сразу. */
    @Override
    public boolean performClick() {
        super.performClick();
        if (isEnabled()) {
            triggered = false; // иначе второй вызов с TalkBack не сработал бы
            fire();
        }
        return true;
    }

    private void startHold() {
        triggered = false;
        pressed = true;
        Haptics.tick(getContext());
        if (animator != null) animator.cancel();
        progress = 0;
        pressedAt = SystemClock.uptimeMillis();
        removeCallbacks(holdStep);
        postOnAnimation(holdStep);
        invalidate();
    }

    /**
     * Отсчёт по часам, а не через ValueAnimator: при включённой настройке «Удалить анимации»
     * аниматор завершается мгновенно, и вызов уходил бы от случайного касания.
     */
    private final Runnable holdStep = new Runnable() {
        @Override
        public void run() {
            if (!pressed) return;
            progress = Math.min(1f, (SystemClock.uptimeMillis() - pressedAt) / (float) Config.HOLD_TO_CALL_MS);
            invalidate();
            if (progress >= 1f) fire();
            else postOnAnimation(this);
        }
    };

    private void cancelHold(boolean showHint) {
        if (!pressed) return;
        pressed = false;
        if (triggered) return;
        if (showHint && listener != null) listener.onReleasedTooEarly();
        resetProgress(true);
    }

    private void fire() {
        if (triggered) return;
        triggered = true;
        pressed = false;
        Haptics.confirm(getContext());
        resetProgress(false);
        if (listener != null) listener.onTrigger();
    }

    private void resetProgress(boolean animate) {
        if (animator != null) animator.cancel();
        if (animate && progress > 0) {
            animator = ValueAnimator.ofFloat(progress, 0f);
            animator.setDuration(200);
            animator.addUpdateListener(a -> {
                progress = (float) a.getAnimatedValue();
                invalidate();
            });
            animator.start();
        } else {
            progress = 0;
            invalidate();
        }
    }

    private boolean isInside(float x, float y) {
        float cx = getWidth() / 2f;
        float cy = getHeight() / 2f;
        float r = Math.min(cx, cy);
        float dx = x - cx;
        float dy = y - cy;
        return dx * dx + dy * dy <= r * r * 1.1f;
    }

    @Override
    protected void onDetachedFromWindow() {
        pressed = false;
        if (animator != null) animator.cancel();
        super.onDetachedFromWindow();
    }
}
