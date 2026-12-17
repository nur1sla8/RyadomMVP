package com.ryadom.app.ui;

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Path;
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
 * нужно удерживать {@link Config#HOLD_TO_CALL_MS}, прогресс рисуется заполнением кнопки, вибро в начале и при срабатывании.
 * Для TalkBack/клавиатуры срабатывает сразу по click — это уже осознанное действие.
 */
public class HoldToCallButton extends View {

    public interface Listener {
        void onTrigger();

        /** Отпустили раньше времени — можно показать подсказку. */
        void onReleasedTooEarly();
    }

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float textSize;
    private final Path clip = new Path();
    private final RectF rect = new RectF();
    private float baseline;

    private final int colorFill;
    private final int colorPressed;
    private final int colorDisabled;
    private final String label;
    private final android.graphics.drawable.Drawable icon;
    private float textX;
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
        colorFill = ContextCompat.getColor(context, R.color.hold_fill);
        colorPressed = ContextCompat.getColor(context, R.color.alert_pressed);
        colorDisabled = ContextCompat.getColor(context, R.color.disabled);
        textPaint.setColor(ContextCompat.getColor(context, R.color.surface));
        textPaint.setTextAlign(Paint.Align.CENTER);
        icon = ContextCompat.getDrawable(context, R.drawable.ic_phone).mutate();
        icon.setTint(ContextCompat.getColor(context, R.color.surface));
        textSize = 17 * getResources().getDisplayMetrics().scaledDensity;
        textPaint.setTypeface(androidx.core.content.res.ResourcesCompat.getFont(getContext(), com.ryadom.app.R.font.nunito_extrabold));
        label = context.getString(R.string.hold_line1);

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

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        clip.reset();
        rect.set(0, 0, w, h);
        clip.addRoundRect(rect, h / 2f, h / 2f, Path.Direction.CW);

        // При крупном системном шрифте подпись не должна выходить за кнопку.
        textPaint.setTextSize(textSize);
        float widest = textPaint.measureText(label);
        float density = getResources().getDisplayMetrics().density;
        int iconSize = Math.round(20 * density);
        float gap = 8 * density;
        float room = w - h / 2f - iconSize - gap;
        if (widest > room && room > 0) textPaint.setTextSize(textSize * room / widest);
        float textWidth = textPaint.measureText(label);
        int left = Math.round((w - iconSize - gap - textWidth) / 2f);
        icon.setBounds(left, (h - iconSize) / 2, left + iconSize, (h + iconSize) / 2);
        textX = left + iconSize + gap + textWidth / 2f;
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        baseline = h / 2f - (fm.ascent + fm.descent) / 2f;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        canvas.save();
        canvas.clipPath(clip);
        fillPaint.setColor(isEnabled() ? colorFill : colorDisabled);
        canvas.drawRect(0, 0, w, h, fillPaint);
        if (progress > 0) {
            fillPaint.setColor(colorPressed);
            canvas.drawRect(0, 0, w * progress, h, fillPaint);
        }
        icon.draw(canvas);
        canvas.drawText(label, textX, baseline, textPaint);
        canvas.restore();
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
        float slop = getHeight() * 0.25f;
        return x >= -slop && y >= -slop && x <= getWidth() + slop && y <= getHeight() + slop;
    }

    @Override
    protected void onDetachedFromWindow() {
        pressed = false;
        if (animator != null) animator.cancel();
        super.onDetachedFromWindow();
    }
}
