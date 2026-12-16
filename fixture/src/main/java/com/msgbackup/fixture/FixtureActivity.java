package com.msgbackup.fixture;

import android.Manifest;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

public final class FixtureActivity extends Activity {

    private static final String CHANNEL = "synthetic_messages";
    private static final int MESSAGE_ID = 100;

    private NotificationManager manager;
    private TextView status;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);

        manager = getSystemService(NotificationManager.class);

        manager.createNotificationChannel(
            new NotificationChannel(
                CHANNEL,
                "Mensajes sinteticos",
                NotificationManager.IMPORTANCE_DEFAULT
            )
        );

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(32, 32, 32, 32);

        TextView title = new TextView(this);
        title.setText("MsgBackup - Laboratorio");
        title.setTextSize(24);
        layout.addView(title);

        status = new TextView(this);
        status.setText("Preparado para realizar pruebas");
        status.setTextSize(18);
        layout.addView(status);

        addButton(layout, "Autorizar notificaciones", () -> {
            if (Build.VERSION.SDK_INT >= 33) {
                requestPermissions(
                    new String[]{
                        Manifest.permission.POST_NOTIFICATIONS
                    },
                    200
                );
            }
        });

        addButton(layout, "Publicar mensaje", () ->
            publish(
                MESSAGE_ID,
                "Contacto de prueba",
                "Este es un mensaje inicial de laboratorio"
            )
        );

        addButton(layout, "Actualizar mensaje", () ->
            publish(
                MESSAGE_ID,
                "Contacto de prueba",
                "Este es el contenido actualizado"
            )
        );

        addButton(layout, "Retirar notificacion", () -> {
            manager.cancel(MESSAGE_ID);
            status.setText("Notificacion retirada");
        });

        addButton(layout, "Publicar segundo mensaje", () ->
            publish(
                101,
                "Contacto de prueba",
                "Segundo mensaje de laboratorio"
            )
        );

        addButton(layout, "Publicar otro contacto", () ->
            publish(
                102,
                "Segundo contacto de prueba",
                "Mensaje de una conversacion diferente"
            )
        );

        addButton(layout, "Publicar resumen de grupo", () ->
            publish(
                103,
                "Grupo de laboratorio",
                "Mensaje de prueba del grupo"
            )
        );

        addButton(layout, "Limpiar notificaciones de prueba", () -> {
            manager.cancelAll();
            status.setText("Notificaciones de prueba retiradas");
        });

        setContentView(layout);
    }

    private void addButton(
        LinearLayout parent,
        String label,
        Runnable action
    ) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setOnClickListener(v -> action.run());
        parent.addView(button);
    }

    private void publish(
        int id,
        String title,
        String body
    ) {

        if (Build.VERSION.SDK_INT >= 33
            && checkSelfPermission(
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED) {

            status.setText("Autoriza las notificaciones primero");
            return;
        }

        if (!manager.areNotificationsEnabled()) {
            status.setText("Notificaciones deshabilitadas");
            return;
        }

        Notification notification =
            new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_dialog_email)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(
                    new Notification.BigTextStyle().bigText(body)
                )
                .setOnlyAlertOnce(true)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .build();

        manager.notify(id, notification);
        status.setText("Publicado: " + body);
    }
}