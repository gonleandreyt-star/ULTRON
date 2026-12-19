package com.ultron.app;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.service.notification.StatusBarNotification;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// MODO FANTASMA: "Ultron, sumi" (2 horas), "modo fantasma por 40 minutos", "sumi até as 18h".
// Enquanto você some: o celular fica em não perturbe (ou no vibrar), quem mandar mensagem recebe UMA resposta
// ("tô ocupado agora, te respondo daqui a pouco") e ele anota quem te procurou e quantas vezes, ligações também.
// "Voltei" (ou o tempo acaba): tudo volta como estava e ele te dá o resumo de 10 segundos.
// "No modo fantasma responde: <texto>" troca a mensagem.
public class Fantasma {
  private static final String U = "^(?:(?:ultron|jarvis)[,\\s]+)?(?:por favor[,\\s]+)?";
  private static final Pattern LIGAR = Pattern.compile(U + "(?:sumi|vou sumir|modo fantasma|ativa o modo fantasma|liga o modo fantasma|"
      + "entra no modo fantasma|fica no meu lugar)"
      + "(?:\\s+(?:por|durante)\\s+(\\d+|uma|duas|tres|meia)\\s+(horas?|minutos?|min|h))?"
      + "(?:\\s+(?:ate|ate as|ate a)\\s+(\\d{1,2})(?:\\s*(?:h|:|horas?)\\s*(\\d{2})?)?)?[.!]*$");
  private static final Pattern SAIR = Pattern.compile(U + "(voltei|to de volta|estou de volta|cheguei|sai do modo fantasma|"
      + "desliga o modo fantasma|desativa o modo fantasma|acabou o fantasma|fim do modo fantasma)[.!]*$");
  private static final Pattern TEXTO = Pattern.compile("^(?:(?:ultron|jarvis)[,\\s]+)?no modo fantasma,? (?:responde|responda|manda|diz)[:,]?\\s+(.+)$",
      Pattern.CASE_INSENSITIVE);
  private static final String FIM = "com.ultron.app.FANTASMA_FIM";

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("jarvis", Context.MODE_PRIVATE);
  }

  static boolean ativo(Context c) {
    long ate = prefs(c).getLong("fantasma_ate", 0);
    return ate > System.currentTimeMillis();
  }

  // ---------- comandos ----------
  static String comando(Context c, String fala) {
    String orig = fala.trim();
    Matcher tx = TEXTO.matcher(orig);
    if (tx.find()) {
      prefs(c).edit().putString("fantasma_texto", tx.group(1).trim()).apply();
      return "Feito. No modo fantasma eu respondo: " + tx.group(1).trim();
    }
    String t = Abridor.normalizar(orig);
    if (SAIR.matcher(t).find()) {
      if (!ativo(c)) return t.contains("fantasma") ? "O modo fantasma já estava desligado, chefe." : null;
      return terminar(c);
    }
    Matcher m = LIGAR.matcher(t);
    if (!m.find()) return null;
    long agora = System.currentTimeMillis(), ate = agora + 2 * 3600000L;
    if (m.group(1) != null) {
      String n = m.group(1);
      double v = n.equals("uma") ? 1 : n.equals("duas") ? 2 : n.equals("tres") ? 3 : n.equals("meia") ? 0.5 : Double.parseDouble(n);
      boolean horas = m.group(2).startsWith("h");
      ate = agora + (long) (v * (horas ? 3600000L : 60000L));
    } else if (m.group(3) != null) {
      Calendar q = Calendar.getInstance();
      int h = Integer.parseInt(m.group(3));
      if (h <= 7) h += 12;
      q.set(Calendar.HOUR_OF_DAY, Math.min(h, 23));
      q.set(Calendar.MINUTE, m.group(4) == null ? 0 : Integer.parseInt(m.group(4)));
      q.set(Calendar.SECOND, 0);
      if (q.getTimeInMillis() <= agora) q.add(Calendar.DAY_OF_MONTH, 1);
      ate = q.getTimeInMillis();
    }
    comecar(c, ate);
    String hora = new SimpleDateFormat("HH:mm", Locale.ROOT).format(new Date(ate));
    return "Modo fantasma até as " + hora + ". Você sumiu, eu seguro as pontas, chefe. Diga voltei quando quiser.";
  }

  private static void comecar(Context c, long ate) {
    SharedPreferences.Editor e = prefs(c).edit().putLong("fantasma_ate", ate).putLong("fantasma_desde", System.currentTimeMillis())
        .putString("fantasma_quem", "{}").putString("fantasma_respondidos", "");
    // silêncio: não perturbe se tiver a permissão, senão o vibrar
    NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
    AudioManager som = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
    if (!prefs(c).contains("fantasma_filtro_antes")) {
      if (nm != null) e.putInt("fantasma_filtro_antes", nm.getCurrentInterruptionFilter());
      if (som != null) e.putInt("fantasma_som_antes", som.getRingerMode());
    }
    e.apply();
    try {
      if (nm != null && nm.isNotificationPolicyAccessGranted()) nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY);
      else if (som != null) som.setRingerMode(AudioManager.RINGER_MODE_VIBRATE);
    } catch (Exception ignorado) {
      // fica como está
    }
    AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
    if (am != null) {
      try {
        if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ate, fim(c));
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ate, fim(c));
      } catch (SecurityException ex) {
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ate, fim(c));
      }
    }
  }

  private static PendingIntent fim(Context c) {
    return PendingIntent.getBroadcast(c, 4646, new Intent(c, Fim.class).setAction(FIM),
        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
  }

  /** Volta tudo como estava e devolve o resumo de quem procurou. */
  static String terminar(Context c) {
    SharedPreferences p = prefs(c);
    NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
    AudioManager som = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
    try {
      if (nm != null && nm.isNotificationPolicyAccessGranted() && p.contains("fantasma_filtro_antes"))
        nm.setInterruptionFilter(p.getInt("fantasma_filtro_antes", NotificationManager.INTERRUPTION_FILTER_ALL));
      if (som != null && p.contains("fantasma_som_antes")) som.setRingerMode(p.getInt("fantasma_som_antes", AudioManager.RINGER_MODE_NORMAL));
    } catch (Exception ignorado) {
      // segue
    }
    AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
    if (am != null) am.cancel(fim(c));
    String resumo = resumo(c);
    p.edit().putLong("fantasma_ate", 0).remove("fantasma_filtro_antes").remove("fantasma_som_antes").apply();
    return resumo;
  }

  private static String resumo(Context c) {
    long desde = prefs(c).getLong("fantasma_desde", System.currentTimeMillis());
    long min = Math.max(1, (System.currentTimeMillis() - desde) / 60000);
    String tempo = min >= 60 ? (min / 60) + (min / 60 == 1 ? " hora" : " horas") + (min % 60 > 0 ? " e " + (min % 60) + " minutos" : "")
        : min + " minutos";
    try {
      JSONObject q = new JSONObject(prefs(c).getString("fantasma_quem", "{}"));
      if (q.length() == 0) return "Voltei ao normal, chefe. Em " + tempo + " ninguém te procurou. Paz total.";
      List<String> ls = new ArrayList<>();
      for (Iterator<String> it = q.keys(); it.hasNext(); ) {
        String quem = it.next();
        JSONObject o = q.getJSONObject(quem);
        int msgs = o.optInt("m"), lig = o.optInt("l");
        String s = quem + (msgs > 0 ? " mandou " + msgs + (msgs == 1 ? " mensagem" : " mensagens") : "")
            + (msgs > 0 && lig > 0 ? " e" : "") + (lig > 0 ? " ligou " + lig + (lig == 1 ? " vez" : " vezes") : "");
        ls.add(s);
      }
      return "Voltei ao normal, chefe. Em " + tempo + ": " + String.join("; ", ls) + ". Quem mandou mensagem já sabe "
          + "que você responde depois.";
    } catch (Exception e) {
      return "Voltei ao normal, chefe.";
    }
  }

  // ---------- enquanto você some ----------
  private static synchronized void contar(Context c, String quem, String tipo) {
    try {
      JSONObject q = new JSONObject(prefs(c).getString("fantasma_quem", "{}"));
      JSONObject o = q.optJSONObject(quem);
      if (o == null) o = new JSONObject();
      o.put(tipo, o.optInt(tipo) + 1);
      q.put(quem, o);
      prefs(c).edit().putString("fantasma_quem", q.toString()).apply();
    } catch (Exception ignorado) {
      // segue
    }
  }

  /** Mensagem chegou (pelo RespostaAuto): anota e responde uma vez por pessoa. */
  static void chegou(Context c, StatusBarNotification sbn, String quem, Notification.Action acao) {
    contar(c, quem, "m");
    Bundle ex = sbn.getNotification().extras;
    boolean grupo = ex.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false)
        || ex.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE) != null;
    String ja = prefs(c).getString("fantasma_respondidos", "");
    String k = "|" + Abridor.normalizar(quem) + "|";
    if (grupo || acao == null || ja.contains(k)) return;
    String texto = prefs(c).getString("fantasma_texto", "Tô ocupado agora, te respondo daqui a pouco.");
    try {
      RemoteInput[] ri = acao.getRemoteInputs();
      if (ri == null || ri.length == 0) return;
      Bundle b = new Bundle();
      for (RemoteInput r : ri) b.putCharSequence(r.getResultKey(), texto);
      Intent i = new Intent();
      RemoteInput.addResultsToIntent(ri, i, b);
      acao.actionIntent.send(c, 0, i);
      prefs(c).edit().putString("fantasma_respondidos", ja + k).apply();
    } catch (Exception ignorado) {
      // sem resposta
    }
  }

  /** Ligação chegou (pelo Porteiro). */
  static void ligou(Context c, String quem) {
    contar(c, quem, "l");
  }

  public static class Fim extends BroadcastReceiver {
    @Override
    public void onReceive(Context contexto, Intent i) {
      Context c = contexto.getApplicationContext();
      if (prefs(c).getLong("fantasma_ate", 0) == 0) return;
      String r = terminar(c);
      Proativo.notificar(c, 4647, "ULTRON: fim do modo fantasma", r, new Intent(c, MainActivity.class));
      Proativo.dizer(c, r, () -> { });
    }
  }
}
