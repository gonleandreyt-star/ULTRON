package com.ultron.app;

import android.app.AlarmManager;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.PowerManager;

import org.json.JSONArray;

import java.util.Calendar;
import java.util.Locale;
import java.util.regex.Pattern;

// MODO SONO: à noite (21h às 4h), se a tela ficar apagada por 25 minutos, o ULTRON entende que você dormiu:
// liga o não perturbe (só passa o que você deixou como prioridade e os alarmes) e guarda as notificações.
// De manhã, quando você desbloqueia, ele desliga tudo e conta quanto você dormiu e quantas vezes acordou.
// "Vou dormir" ativa na hora. "Quanto eu dormi?", "minha semana de sono", "liga/desliga o modo sono".
public class Sono {
  private static final String CHECAR = "com.ultron.app.SONO_CHECAR";
  private static final long ESPERA = 25 * 60000L;
  private static final String U = "^(?:(?:ultron|jarvis)[,\\s]+)?(?:por favor[,\\s]+)?";
  private static final Pattern LIGAR = Pattern.compile(U + "(liga|ativa|desliga|desativa)(?:r)? (?:o )?modo sono[.!]*$");
  private static final Pattern DORMIR = Pattern.compile(U + "(?:vou dormir|to indo dormir|estou indo dormir|hora de dormir|modo sono agora)[.!]*$");
  private static final Pattern QUANTO = Pattern.compile("\\bquanto (?:tempo )?(?:eu )?dormi\\b|\\bcomo foi (?:meu|o meu) sono\\b");
  private static final Pattern SEMANA = Pattern.compile("\\b(?:minha )?semana de sono\\b|\\bquanto (?:eu )?dormi (?:essa|nessa|na) semana\\b|\\bmedia de sono\\b");
  private static boolean iniciado = false;

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("jarvis", Context.MODE_PRIVATE);
  }

  static boolean ligado(Context c) {
    return prefs(c).getBoolean("sono_ligado", true);
  }

  static boolean dormindo(Context c) {
    return prefs(c).getLong("sono_inicio", 0) > 0;
  }

  // ---------- comandos ----------
  static String comando(Context c, String fala) {
    String t = Abridor.normalizar(fala.trim());
    java.util.regex.Matcher m;
    if ((m = LIGAR.matcher(t)).find()) {
      boolean ligar = m.group(1).matches("liga|ativa");
      prefs(c).edit().putBoolean("sono_ligado", ligar).apply();
      if (!ligar && dormindo(c)) acordar(c, false);
      return ligar ? "Modo sono ligado. Quando você dormir, eu cuido do resto, chefe." + avisoPermissao(c)
          : "Modo sono desligado, chefe.";
    }
    if (SEMANA.matcher(t).find()) return semana(c);
    if (QUANTO.matcher(t).find()) {
      String u = prefs(c).getString("sono_ultimo", "");
      if (dormindo(c)) return "Você ainda está no modo sono, chefe. Deveria estar dormindo.";
      return u.isEmpty() ? "Ainda não medi nenhuma noite sua, chefe. Hoje à noite eu começo." : u;
    }
    if (DORMIR.matcher(t).find()) {
      comecar(c, System.currentTimeMillis());
      return "Boa noite, chefe. Modo sono ativo: silenciei o celular e de manhã te conto como foi." + avisoPermissao(c);
    }
    return null;
  }

  private static String avisoPermissao(Context c) {
    NotificationManager nm = c.getSystemService(NotificationManager.class);
    return nm != null && nm.isNotificationPolicyAccessGranted() ? ""
        : " Para eu silenciar sozinho, me dê o acesso Não perturbe nas configurações.";
  }

  // ---------- olhos na tela (registrado pelo Controle, que fica sempre ligado) ----------
  static void iniciar(Context contexto) {
    if (iniciado) return;
    final Context c = contexto.getApplicationContext();
    IntentFilter f = new IntentFilter();
    f.addAction(Intent.ACTION_SCREEN_OFF);
    f.addAction(Intent.ACTION_SCREEN_ON);
    f.addAction(Intent.ACTION_USER_PRESENT);
    try {
      c.registerReceiver(new BroadcastReceiver() {
        @Override
        public void onReceive(Context x, Intent i) {
          tela(c, i.getAction());
        }
      }, f);
      iniciado = true;
    } catch (Exception ignorado) {
      // sem o receptor
    }
  }

  private static void tela(Context c, String acao) {
    if (!ligado(c) || acao == null) return;
    int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
    long agora = System.currentTimeMillis();
    if (Intent.ACTION_SCREEN_OFF.equals(acao)) {
      if (dormindo(c)) return;
      if (h >= 21 || h < 4) {
        prefs(c).edit().putLong("sono_candidato", agora).apply();
        agendar(c, agora + ESPERA);
      }
    } else if (Intent.ACTION_SCREEN_ON.equals(acao)) {
      if (!dormindo(c)) {
        prefs(c).edit().remove("sono_candidato").apply(); // ainda acordado
      }
    } else if (Intent.ACTION_USER_PRESENT.equals(acao) && dormindo(c)) {
      long inicio = prefs(c).getLong("sono_inicio", 0);
      if (h >= 5 && h < 14 && agora - inicio > 3 * 3600000L) acordar(c, true);
      else prefs(c).edit().putInt("sono_despertares", prefs(c).getInt("sono_despertares", 0) + 1).apply();
    }
  }

  private static void agendar(Context c, long quando) {
    AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
    if (am == null) return;
    PendingIntent p = PendingIntent.getBroadcast(c, 6161, new Intent(c, Checar.class).setAction(CHECAR),
        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, quando, p);
  }

  /** 25 minutos depois de apagar a tela: ainda apagada? Então dormiu. */
  public static class Checar extends BroadcastReceiver {
    @Override
    public void onReceive(Context contexto, Intent i) {
      Context c = contexto.getApplicationContext();
      long candidato = prefs(c).getLong("sono_candidato", 0);
      PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
      if (candidato == 0 || dormindo(c) || (pm != null && pm.isInteractive())) return;
      if (System.currentTimeMillis() - candidato < ESPERA - 60000) return;
      comecar(c, candidato);
    }
  }

  private static void comecar(Context c, long inicio) {
    SharedPreferences.Editor e = prefs(c).edit().putLong("sono_inicio", inicio).putInt("sono_despertares", 0).remove("sono_candidato");
    NotificationManager nm = c.getSystemService(NotificationManager.class);
    if (nm != null && nm.isNotificationPolicyAccessGranted()) {
      int antes = nm.getCurrentInterruptionFilter();
      e.putInt("sono_filtro_antes", antes);
      if (antes == NotificationManager.INTERRUPTION_FILTER_ALL) nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY);
    }
    e.apply();
  }

  private static void acordar(Context c, boolean contar) {
    long inicio = prefs(c).getLong("sono_inicio", 0);
    int despertares = prefs(c).getInt("sono_despertares", 0);
    SharedPreferences.Editor e = prefs(c).edit().remove("sono_inicio");
    NotificationManager nm = c.getSystemService(NotificationManager.class);
    int antes = prefs(c).getInt("sono_filtro_antes", -1);
    if (nm != null && antes != -1 && nm.isNotificationPolicyAccessGranted()) {
      try {
        nm.setInterruptionFilter(antes);
      } catch (Exception ignorado) {
        // segue
      }
    }
    e.remove("sono_filtro_antes");
    if (!contar || inicio == 0) {
      e.apply();
      return;
    }
    long ms = System.currentTimeMillis() - inicio;
    String dur = Bloqueio.duracao(ms);
    String nota = ms < 6 * 3600000L ? "Pouco, chefe. Hoje vai ser na base da ironia e do café."
        : ms > 9 * 3600000L ? "Dormiu como um servidor em manutenção, chefe."
        : "Noite decente, chefe. Sistemas recarregados.";
    String texto = "Você dormiu " + dur + (despertares > 0 ? " e acordou " + despertares + (despertares == 1 ? " vez" : " vezes")
        + " no meio da noite" : " direto") + ". " + nota;
    e.putString("sono_ultimo", texto);
    try {
      JSONArray h = new JSONArray(prefs(c).getString("sono_historico", "[]"));
      h.put(ms / 60000);
      while (h.length() > 14) h.remove(0);
      e.putString("sono_historico", h.toString());
    } catch (Exception ignorado) {
      // segue
    }
    e.apply();
    Proativo.notificar(c, 6162, "ULTRON: bom dia", texto, new Intent(c, MainActivity.class));
  }

  private static String semana(Context c) {
    try {
      JSONArray h = new JSONArray(prefs(c).getString("sono_historico", "[]"));
      int n = Math.min(7, h.length());
      if (n == 0) return "Ainda não tenho noites suas medidas, chefe.";
      long soma = 0, menor = Long.MAX_VALUE, maior = 0;
      Grafico.Dados d = new Grafico.Dados();
      d.titulo = "SONO · ÚLTIMAS " + n + " NOITES";
      d.tipo = Grafico.LINHA;
      d.rotulos = new String[n];
      d.valores = new float[n];
      for (int i = 0; i < n; i++) {
        long min = h.getLong(h.length() - n + i);
        soma += min;
        menor = Math.min(menor, min);
        maior = Math.max(maior, min);
        d.rotulos[i] = "N" + (i + 1);
        d.valores[i] = min / 60f;
      }
      if (n >= 2) Grafico.pendente = d;
      long media = soma / n;
      return String.format(Locale.ROOT, "Média de %s por noite nas últimas %d noites. A melhor teve %s e a pior %s.%s",
          Bloqueio.duracao(media * 60000), n, Bloqueio.duracao(maior * 60000), Bloqueio.duracao(menor * 60000),
          media < 7 * 60 ? " Abaixo das 7 horas, chefe. Seu cérebro agradeceria mais." : "");
    } catch (Exception e) {
      return "Não consegui ler seu histórico de sono, chefe.";
    }
  }
}
