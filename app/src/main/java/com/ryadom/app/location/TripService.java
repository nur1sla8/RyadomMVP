package com.ryadom.app.location;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;

import com.ryadom.app.App;
import com.ryadom.app.R;
import com.ryadom.app.data.HelpRepository;
import com.ryadom.app.data.Snapshot;
import com.ryadom.app.model.HelpRequest;
import com.ryadom.app.ui.volunteer.VolunteerActiveTaskActivity;

/**
 * Пока волонтёр в пути, передаёт координаты, даже если он переключился в навигатор или погасил экран.
 * Работает с видимым уведомлением и останавливается сама, как только заявка завершена или отменена.
 */
public final class TripService extends Service implements HelpRepository.Listener {

    private static final String CHANNEL = "trip";
    private static final String EXTRA_REQUEST = "request";

    private HelpRepository repo;
    private String requestId;

    /** Вызывать с открытого экрана. Без разрешения на геолокацию ничего не делает. */
    public static void start(Context ctx, String requestId) {
        if (!LocationProvider.hasPermission(ctx)) return;
        ContextCompat.startForegroundService(ctx,
                new Intent(ctx, TripService.class).putExtra(EXTRA_REQUEST, requestId));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        requestId = intent.getStringExtra(EXTRA_REQUEST);
        ServiceCompat.startForeground(this, 1, notification(), Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                ? ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION : 0);
        App.get().locationTracker().start(this, true);
        if (repo == null) {
            repo = App.get().repository();
            repo.addListener(this);
        }
        return START_NOT_STICKY;
    }

    private Notification notification() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(
                    CHANNEL, androidx.core.content.ContextCompat.getContextForLanguage(this).getString(R.string.trip_channel), NotificationManager.IMPORTANCE_LOW));
        }
        PendingIntent open = PendingIntent.getActivity(this, 0,
                VolunteerActiveTaskActivity.intent(this, requestId).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_place)
                .setContentTitle(androidx.core.content.ContextCompat.getContextForLanguage(this).getString(R.string.trip_title))
                .setContentText(androidx.core.content.ContextCompat.getContextForLanguage(this).getString(R.string.trip_text))
                .setContentIntent(open)
                .setOngoing(true)
                .build();
    }

    @Override
    public void onSnapshot(Snapshot s) {
        if (!s.connected) return; // короткий обрыв связи — не повод прекращать поездку
        HelpRequest r = s.find(requestId);
        if (r == null || !r.isActive()) stopSelf();
    }

    @Override
    public void onDestroy() {
        if (repo != null) repo.removeListener(this);
        App.get().locationTracker().stop(this);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
