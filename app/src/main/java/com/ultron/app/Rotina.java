package com.ultron.app;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.view.accessibility.AccessibilityEvent;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

// ANTECIPAR A ROTINA: o ULTRON observa (só neste celular) a que horas você abre cada app e a que horas sai de casa
// (quando o Wi-Fi de casa cai). Quando algo se repete em pelo menos 4 dias das últimas 2 semanas, no mesmo
// horário (janela de 15 min, dias úteis separados do fim de semana), vira hábito. Dez minutos antes, ele se adianta:
// "Chefe, daqui a pouco você costuma sair. Chuva em 40 minutos." ou "Costuma abrir o Spotify agora. Toque para abrir."
// "O que você aprendeu da minha rotina?", "liga/desliga a antecipação", "esquece minha rotina".
public class Rotina {
  private static final String AVISAR = "com.ultron.app.ROTINA";
  static final String SAIDA = "@saida";
  private static final int DIAS_MIN = 4;
  private static final String U = "^(?:(?:ultron|jarvis)[,\\s]+)?(?:por favor[,\\s]+)?";
  private static final Pattern VER = Pattern.compile("\\b(o que (?:voce )?(?:aprendeu|sabe) (?:da|sobre a) minha rotina|qual (?:e )?a minha rotina|meus habitos)\\b");
  private static final Pattern LIGAR = Pattern.compile(U + "(liga|ativa|desliga|desativa|para|pare)(?:r)? (?:a |de )?(?:antecipacao|antecipar|modo antecipacao)(?: da rotina)?[.!]*$");
  private static final Pattern ESQUECER = Pattern.compile(U + "(?:esquece|apaga|zera)(?: a)? minha rotina[.!]*$");
  private static final Map<String, Long> ultimoEvento = new HashMap<>();

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("jarvis", Context.MODE_PRIVATE);
  }

  static boolean ligada(Context c) {
    return prefs(c).getBoolean("rot_ligada", true);
  }

  // ---------- aprender ----------
  /** Do Controle: um app veio para a frente. */
  static void evento(Context c, AccessibilityEvent e) {
    if (e.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || e.getPackageName() == null) return;
    String pkg = e.getPackageName().toString();
    if (pkg.equals(c.getPackageName()) || pkg.equals("com.android.systemui") || pkg.contains("launcher")
        || pkg.contains("inputmethod") || pkg.equals("android")) return;
    long agora = System.currentTimeMillis();
    Long antes = ultimoEvento.get(pkg);
    if (antes != null && agora - antes < 20 * 60000L) return; // mesma sessão
    ultimoEvento.put(pkg, agora);
    registrar(c, pkg);
  }

  /** Do Lembrador: o Wi-Fi de casa caiu (saiu de casa). */
  static void saiu(Context c) {
    registrar(c, SAIDA);
  }

  private static synchronized void registrar(Context c, String o) {
    Calendar k = Calendar.getInstance();
    String chave = o + "|" + tipoDia(k) + "|" + faixa(k);
    String dia = new SimpleDateFormat("yyyyMMdd", Locale.ROOT).format(k.getTime());
    try {
      JSONObject j = new JSONObject(prefs(c).getString("rot_dados", "{}"));
      JSONArray dias = j.optJSONArray(chave);
      if (dias == null) dias = new JSONArray();
      for (int i = 0; i < dias.length(); i++) if (dias.getString(i).equals(dia)) return;
      dias.put(dia);
      JSONArray novo = new JSONArray(); // guarda só os últimos 14 dias
      String limite = new SimpleDateFormat("yyyyMMdd", Locale.ROOT).format(new Date(System.currentTimeMillis() - 14 * 86400_000L));
      for (int i = 0; i < dias.length(); i++) if (dias.getString(i).compareTo(limite) > 0) novo.put(dias.getString(i));
      j.put(chave, novo);
      if (j.length() > 600) limpar(j, limite);
      prefs(c).edit().putString("rot_dados", j.toString()).apply();
      if (novo.length() == DIAS_MIN) agendar(c); // acabou de virar hábito
    } catch (Exception ignorado) {
      // dado corrompido: recomeça
      prefs(c).edit().remove("rot_dados").apply();
    }
  }

  private static void limpar(JSONObject j, String limite) throws Exception {
    List<String> fora = new ArrayList<>();
    Iterator<String> it = j.keys();
    while (it.hasNext()) {
      String k = it.next();
      JSONArray a = j.getJSONArray(k);
      if (a.length() == 0 || a.getString(a.length() - 1).compareTo(limite) <= 0) fora.add(k);
    }
    for (String k : fora) j.remove(k);
  }

  private static String tipoDia(Calendar k) {
    int d = k.get(Calendar.DAY_OF_WEEK);
    return d == Calendar.SATURDAY || d == Calendar.SUNDAY ? "fds" : "util";
  }

  private static int faixa(Calendar k) {
    return (k.get(Calendar.HOUR_OF_DAY) * 60 + k.get(Calendar.MINUTE)) / 15;
  }

  /** Hábitos: {o que, tipo de dia, faixa de 15 min, quantos dias}. */
  static List<String[]> habitos(Context c) {
    List<String[]> r = new ArrayList<>();
    try {
      JSONObject j = new JSONObject(prefs(c).getString("rot_dados", "{}"));
      String limite = new SimpleDateFormat("yyyyMMdd", Locale.ROOT).format(new Date(System.currentTimeMillis() - 14 * 86400_000L));
      Iterator<String> it = j.keys();
      while (it.hasNext()) {
        String k = it.next();
        JSONArray a = j.getJSONArray(k);
        int n = 0;
        for (int i = 0; i < a.length(); i++) if (a.getString(i).compareTo(limite) > 0) n++;
        if (n < DIAS_MIN) continue;
        String[] p = k.split("\\|");
        if (p.length == 3) r.add(new String[]{p[0], p[1], p[2], String.valueOf(n)});
      }
    } catch (Exception ignorado) {
      // sem dados
    }
    return r;
  }

  // ---------- antecipar ----------
  /** Marca o próximo aviso (10 minutos antes do próximo hábito). */
  static void agendar(Context c) {
    AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
    if (am == null) return;
    PendingIntent p = PendingIntent.getBroadcast(c, 5454, new Intent(c, Aviso.class).setAction(AVISAR),
        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    am.cancel(p);
    if (!ligada(c)) return;
    long proximo = Long.MAX_VALUE;
    long agora = System.currentTimeMillis();
    for (String[] h : habitos(c)) {
      for (int d = 0; d <= 7; d++) {
        Calendar k = Calendar.getInstance();
        k.add(Calendar.DAY_OF_MONTH, d);
        if (!tipoDia(k).equals(h[1])) continue;
        int min = Integer.parseInt(h[2]) * 15 - 10;
        k.set(Calendar.HOUR_OF_DAY, 0);
        k.set(Calendar.MINUTE, 0);
        k.set(Calendar.SECOND, 0);
        k.add(Calendar.MINUTE, min);
        if (k.getTimeInMillis() > agora + 60000L) {
          proximo = Math.min(proximo, k.getTimeInMillis());
          break;
        }
      }
    }
    if (proximo == Long.MAX_VALUE) return;
    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, proximo, p);
  }

  public static class Aviso extends BroadcastReceiver {
    @Override
    public void onReceive(Context contexto, Intent i) {
      final Context c = contexto.getApplicationContext();
      if (!ligada(c)) return;
      final PendingResult fim = goAsync();
      new Thread(() -> {
        try {
          avisar(c);
        } catch (Exception ignorado) {
          // tenta no próximo
        }
        agendar(c);
        fim.finish();
      }).start();
    }
  }

  private static void avisar(Context c) {
    Calendar k = Calendar.getInstance();
    k.add(Calendar.MINUTE, 10);
    String tipo = tipoDia(k);
    int f = faixa(k);
    String chaveHoje = new SimpleDateFormat("yyyyMMdd", Locale.ROOT).format(new Date());
    for (String[] h : habitos(c)) {
      if (!h[1].equals(tipo) || Math.abs(Integer.parseInt(h[2]) - f) > 1) continue;
      String ja = "rot_avisado_" + h[0] + "_" + chaveHoje;
      if (prefs(c).getBoolean(ja, false)) continue;
      prefs(c).edit().putBoolean(ja, true).apply();
      if (Fantasma.ativo(c)) return;
      if (h[0].equals(SAIDA)) {
        String tempo = null;
        try {
          tempo = Ambiente.previsao(c);
        } catch (Exception ignorado) {
          // sem previsão
        }
        String texto = "Chefe, daqui a pouco é a hora em que você costuma sair. "
            + (tempo != null ? tempo : "") + (Lembrador.vigiando(c) ? " Confira se está levando o fone." : "");
        Proativo.notificar(c, 5455, "ULTRON: antecipando sua saída", texto.trim(), new Intent(c, MainActivity.class));
        Proativo.dizer(c, texto.trim(), () -> { });
      } else {
        Intent abrir = c.getPackageManager().getLaunchIntentForPackage(h[0]);
        if (abrir == null) continue;
        String nome = nomeApp(c, h[0]);
        Proativo.notificar(c, 5456, "ULTRON: " + nome + " pronto",
            "Você costuma abrir o " + nome + " por volta desta hora. Toque para abrir.", abrir);
      }
    }
  }

  static String nomeApp(Context c, String pkg) {
    try {
      PackageManager pm = c.getPackageManager();
      ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
      return pm.getApplicationLabel(ai).toString();
    } catch (Exception e) {
      return pkg;
    }
  }

  // ---------- comandos ----------
  static String comando(Context c, String fala) {
    String t = Abridor.normalizar(fala.trim());
    java.util.regex.Matcher m;
    if ((m = LIGAR.matcher(t)).find()) {
      boolean ligar = m.group(1).matches("liga|ativa");
      prefs(c).edit().putBoolean("rot_ligada", ligar).apply();
      agendar(c);
      return ligar ? "Antecipação ligada. Eu vou chegar antes de você precisar, chefe."
          : "Antecipação desligada. Continuo aprendendo, mas fico quieto.";
    }
    if (ESQUECER.matcher(t).find()) {
      prefs(c).edit().remove("rot_dados").apply();
      agendar(c);
      return "Rotina apagada. Vou te conhecer de novo do zero, chefe.";
    }
    if (!VER.matcher(t).find()) return null;
    List<String[]> hs = habitos(c);
    if (hs.isEmpty()) return "Ainda estou te observando, chefe. Preciso de uns " + DIAS_MIN
        + " dias repetindo a mesma coisa no mesmo horário para chamar de hábito. Volte em alguns dias.";
    hs.sort((a, b) -> a[1].equals(b[1]) ? Integer.compare(Integer.parseInt(a[2]), Integer.parseInt(b[2])) : a[1].compareTo(b[1]));
    List<String> ditos = new ArrayList<>();
    for (String[] h : hs) {
      int min = Integer.parseInt(h[2]) * 15;
      String hora = String.format(Locale.ROOT, "%d:%02d", min / 60, min % 60);
      String quando = h[1].equals("util") ? "nos dias úteis" : "no fim de semana";
      String oque = h[0].equals(SAIDA) ? "sai de casa" : "abre o " + nomeApp(c, h[0]);
      ditos.add(quando + ", por volta das " + hora + ", você " + oque);
      if (ditos.size() >= 8) break;
    }
    return "Já percebi isto, chefe: " + String.join("; ", ditos) + ". Eu me adianto uns 10 minutos antes.";
  }
}
