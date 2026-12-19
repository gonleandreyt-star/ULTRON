package com.ultron.app;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import java.util.Calendar;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// DESPERTADOR QUE CONVERSA: "me acorda às 6", "me acorda todo dia às 6 e meia", "de segunda a sexta me acorda às 7".
// Na hora ele acende a tela e te acorda falando (mesmo no silencioso, pelo volume do alarme): hora, que é dia de quê,
// e pede para você responder. Se não responder, aumenta o volume e insiste, cada vez com mais ironia; na 6ª vez
// toca o alarme de verdade até você falar ou tocar no holograma. Acordou? Ele te dá o resumo da manhã.
// "Cancela o despertador", "que horas você me acorda?". ("Alarme às 6" continua sendo o alarme do relógio.)
public class Despertar {
  static final String ACAO = "com.ultron.app.DESPERTAR";
  private static final String U = "^(?:(?:ultron|jarvis)[,\\s]+)?(?:por favor[,\\s]+)?";
  private static final Pattern MARCAR = Pattern.compile(U + "(?:(todo dia|todos os dias|de segunda a sexta|dias uteis|em dias uteis)\\s+)?"
      + "(?:me acorda|me acorde|me desperta|me desperte|despertador falante|acorda eu)"
      + "(?:\\s+(todo dia|todos os dias|de segunda a sexta|nos dias uteis|em dias uteis|amanha))?"
      + "(?:\\s+(?:as|a|para as|pras))?\\s+(\\d{1,2})(?:\\s*(?:h|:|horas?)?\\s*(?:e\\s*)?(\\d{2}|meia))?(?:\\s*(?:horas?|h))?"
      + "(?:\\s+(todo dia|todos os dias|de segunda a sexta|nos dias uteis|em dias uteis))?(?:\\s+da (manha|tarde|noite))?[.!]*$");
  private static final Pattern CANCELAR = Pattern.compile(U + "(cancela|cancele|desliga|desligue|tira|tire|apaga)( o)? (despertador"
      + "( falante)?|meu despertador)[.!]*$|" + U + "nao (precisa )?me acorda(r)?( amanha)?[.!]*$");
  private static final Pattern STATUS = Pattern.compile("\\b(que horas (voce )?(vai )?me acorda|qual (e )?(o )?(meu )?despertador|"
      + "a que horas eu acordo)\\b");

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("jarvis", Context.MODE_PRIVATE);
  }

  static String comando(Context c, String fala) {
    String t = Despertador.numerais(Abridor.normalizar(fala.trim()));
    if (CANCELAR.matcher(t).find()) {
      prefs(c).edit().putInt("desp_min", -1).apply();
      agendar(c);
      return "Despertador desligado, chefe. Durma o quanto quiser. Ou não.";
    }
    if (STATUS.matcher(t).find()) {
      int m = prefs(c).getInt("desp_min", -1);
      if (m < 0) return "Nenhum despertador meu marcado, chefe.";
      return "Te acordo " + repeticao(prefs(c).getString("desp_rep", "uma")) + " às " + hora(m) + ", chefe.";
    }
    Matcher m = MARCAR.matcher(t);
    if (!m.find()) return null;
    int h = Integer.parseInt(m.group(3));
    String mm = m.group(4);
    int min = mm == null ? 0 : mm.equals("meia") ? 30 : Integer.parseInt(mm);
    if ("tarde".equals(m.group(6)) || "noite".equals(m.group(6))) { if (h < 12) h += 12; }
    if (h > 23 || min > 59) return "Esse horário não existe, chefe.";
    String rep = "uma";
    for (String g : new String[]{m.group(1), m.group(2), m.group(5)}) {
      if (g == null) continue;
      if (g.contains("todo")) rep = "todo";
      else if (g.contains("segunda") || g.contains("uteis")) rep = "uteis";
    }
    prefs(c).edit().putInt("desp_min", h * 60 + min).putString("desp_rep", rep).apply();
    agendar(c);
    return "Feito. Te acordo " + repeticao(rep) + " às " + hora(h * 60 + min) + ", conversando. Se você não responder, eu "
        + "insisto. Pode confiar, eu sou chato.";
  }

  private static String repeticao(String rep) {
    return rep.equals("todo") ? "todo dia" : rep.equals("uteis") ? "de segunda a sexta" : "uma vez";
  }

  private static String hora(int minutos) {
    int h = minutos / 60, m = minutos % 60;
    return m == 0 ? h + "h" : String.format(Locale.ROOT, "%dh%02d", h, m);
  }

  /** Marca o próximo despertar como alarme de verdade do Android (aparece o reloginho e acorda o celular). */
  static void agendar(Context c) {
    AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
    if (am == null) return;
    Intent abrir = new Intent(c, MainActivity.class).setAction(ACAO)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
    PendingIntent p = PendingIntent.getActivity(c, 4848, abrir, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    am.cancel(p);
    int min = prefs(c).getInt("desp_min", -1);
    if (min < 0) return;
    String rep = prefs(c).getString("desp_rep", "uma");
    Calendar q = Calendar.getInstance();
    q.set(Calendar.HOUR_OF_DAY, min / 60);
    q.set(Calendar.MINUTE, min % 60);
    q.set(Calendar.SECOND, 0);
    q.set(Calendar.MILLISECOND, 0);
    if (q.getTimeInMillis() <= System.currentTimeMillis() + 30000) q.add(Calendar.DAY_OF_MONTH, 1);
    if (rep.equals("uteis")) {
      while (q.get(Calendar.DAY_OF_WEEK) == Calendar.SATURDAY || q.get(Calendar.DAY_OF_WEEK) == Calendar.SUNDAY)
        q.add(Calendar.DAY_OF_MONTH, 1);
    }
    try {
      am.setAlarmClock(new AlarmManager.AlarmClockInfo(q.getTimeInMillis(), p), p);
    } catch (Exception e) {
      am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, q.getTimeInMillis(), p);
    }
  }

  /** Tocou: se era uma vez só, desliga; se repete, marca o próximo. */
  static void tocou(Context c) {
    if (prefs(c).getString("desp_rep", "uma").equals("uma")) prefs(c).edit().putInt("desp_min", -1).apply();
    agendar(c);
  }

  /** O que ele fala em cada tentativa, subindo o tom. */
  static String frase(int tentativa) {
    Calendar k = Calendar.getInstance();
    String agora = hora(k.get(Calendar.HOUR_OF_DAY) * 60 + k.get(Calendar.MINUTE));
    String dia = new java.text.SimpleDateFormat("EEEE", new Locale("pt", "BR")).format(k.getTime());
    switch (tentativa) {
      case 1:
        return "Bom dia, chefe. São " + agora + " de " + dia + ". Hora de acordar. Fala comigo pra eu saber que você está vivo.";
      case 2:
        return "Chefe. Ainda estou esperando. Diz qualquer coisa, até um resmungo serve.";
      case 3:
        return "Chefe, já são " + agora + ". Eu tenho o dia inteiro, você não. Acorda.";
      case 4:
        return "Último aviso educado. Se você não responder, eu passo para o modo irritante.";
      default:
        return "Modo irritante ativado. Bom dia. Bom dia. Bom dia. Você pediu por isso.";
    }
  }
}
