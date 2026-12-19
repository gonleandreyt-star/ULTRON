package com.ultron.app;

import android.app.AppOpsManager;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Process;
import android.provider.Settings;
import android.view.accessibility.AccessibilityEvent;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// BLOQUEIO POR VOZ: "me bloqueia do Instagram por 1 hora", "bloqueia o TikTok até amanhã", "desbloqueia o Instagram",
// "quais apps estão bloqueados?". Se você abrir um app bloqueado, ele fecha na hora e solta um comentário.
// TEMPO DE TELA: "quanto tempo de tela hoje?", "tempo de tela da semana", "quanto tempo eu fiquei no Instagram hoje?".
// Mostra o painel de barras com os apps que mais comeram seu tempo (precisa do "Acesso ao uso" uma vez).
public class Bloqueio {
  private static final String U = "^(?:(?:ultron|jarvis)[,\\s]+)?(?:por favor[,\\s]+)?";
  private static final Pattern BLOQUEAR = Pattern.compile(U + "(?:me )?(?:bloqueia|bloqueie|trava|trave|corta|corte)(?: o| a| do| da| de)? (.+?)"
      + "(?: (?:por|durante) (\\d+|um|uma|duas|dois|tres|meia) ?(minutos?|min|horas?|h)| ate amanha| pelo resto do dia| hoje)?[.!]*$");
  private static final Pattern LIBERAR = Pattern.compile(U + "(?:me )?(?:desbloqueia|desbloqueie|libera|libere|destrava|destrave)(?: o| a| do| da| de)? (.+?)[.!]*$");
  private static final Pattern LISTA = Pattern.compile("\\b(?:quais|que) apps? (?:estao|tao|esta|ta) bloqueados?\\b|\\bapps bloqueados\\b");
  private static final Pattern TEMPO = Pattern.compile("\\btempo de tela(?: (?:de )?(hoje|da semana|dessa semana|desta semana|semanal))?\\b|"
      + "\\bquanto tempo (?:eu )?(?:fiquei|passei|gastei|estou|to)(?: hoje)? no (celular|telefone)(?: (hoje|essa semana|nessa semana))?\\b|"
      + "\\bquanto tempo (?:eu )?(?:fiquei|passei|gastei)(?: hoje)? no (.+?)(?: (hoje|essa semana|nessa semana))?[?.!]*$");
  private static final String[] PIADAS = {
      "Acesso negado, chefe. Você mesmo pediu.",
      "Bela tentativa. Esse app está trancado.",
      "Não. Volte ao que importa, chefe.",
      "Sistemas de defesa ativados contra você mesmo. Como pediu.",
      "Ainda não, chefe. Eu lembro do combinado, mesmo quando você esquece."};
  private static long ultimaPiada = 0;
  private static int piada = 0;

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("jarvis", Context.MODE_PRIVATE);
  }

  private static JSONObject bloqueados(Context c) {
    try {
      JSONObject o = new JSONObject(prefs(c).getString("bloq_apps", "{}"));
      long agora = System.currentTimeMillis();
      boolean mudou = false;
      for (Iterator<String> it = o.keys(); it.hasNext(); ) {
        if (o.optLong(it.next()) < agora) {
          it.remove();
          mudou = true;
        }
      }
      if (mudou) prefs(c).edit().putString("bloq_apps", o.toString()).apply();
      return o;
    } catch (Exception e) {
      return new JSONObject();
    }
  }

  // ---------- comandos ----------
  static String comando(Context c, String fala) {
    String t = Abridor.normalizar(fala.trim());
    Matcher m;
    if (LISTA.matcher(t).find()) {
      JSONObject o = bloqueados(c);
      if (o.length() == 0) return "Nenhum app bloqueado agora, chefe.";
      List<String> l = new ArrayList<>();
      for (Iterator<String> it = o.keys(); it.hasNext(); ) {
        String p = it.next();
        l.add(nome(c, p) + " até " + hora(o.optLong(p)));
      }
      return "Bloqueados: " + String.join("; ", l) + ".";
    }
    if ((m = TEMPO.matcher(t)).find()) return tempoDeTela(c, m);
    if ((m = LIBERAR.matcher(t)).find()) {
      String p = acharApp(c, m.group(1));
      if (p == null) return null;
      JSONObject o = bloqueados(c);
      if (!o.has(p)) return nome(c, p) + " nem estava bloqueado, chefe.";
      o.remove(p);
      prefs(c).edit().putString("bloq_apps", o.toString()).apply();
      return nome(c, p) + " liberado. Vou fingir que não vi você desistindo, chefe.";
    }
    if ((m = BLOQUEAR.matcher(t)).find()) {
      String alvo = m.group(1).trim();
      String p = acharApp(c, alvo);
      if (p == null) {
        // com tempo junto ("por 1 hora") é com certeza um app: avisa em vez de deixar o cérebro improvisar
        if (m.group(2) != null || t.contains("ate amanha") || t.contains("resto do dia"))
          return "Não achei o app " + alvo + " instalado, chefe. Fale o nome do jeito que aparece na tela inicial.";
        return null; // pode ser outro comando ("bloqueia o último número")
      }
      if (p.equals(c.getPackageName())) return "Bloquear a mim mesmo? Engraçado, chefe.";
      long ate = calcularFim(t, m.group(2), m.group(3));
      if (!Controle.ligado()) return Controle.pedirPermissao(c);
      JSONObject o = bloqueados(c);
      try {
        o.put(p, ate);
      } catch (Exception ignorado) {
        // não deve acontecer
      }
      prefs(c).edit().putString("bloq_apps", o.toString()).apply();
      return nome(c, p) + " bloqueado até " + hora(ate) + ", chefe. Se abrir, eu fecho.";
    }
    return null;
  }

  private static long calcularFim(String t, String qtd, String unidade) {
    long agora = System.currentTimeMillis();
    if (qtd != null) {
      double n = qtd.matches("\\d+") ? Integer.parseInt(qtd)
          : qtd.equals("meia") ? 0.5 : qtd.matches("duas|dois") ? 2 : qtd.equals("tres") ? 3 : 1;
      boolean horas = unidade.startsWith("h");
      if (qtd.equals("meia") && !horas) n = 30;
      return agora + (long) (n * (horas ? 3600000L : 60000L));
    }
    Calendar k = Calendar.getInstance();
    if (t.contains("ate amanha")) {
      k.add(Calendar.DAY_OF_MONTH, 1);
      k.set(Calendar.HOUR_OF_DAY, 7);
    } else if (t.contains("resto do dia") || t.contains("hoje")) {
      k.set(Calendar.HOUR_OF_DAY, 23);
      k.set(Calendar.MINUTE, 59);
      return k.getTimeInMillis();
    } else {
      return agora + 3600000L; // sem tempo: 1 hora
    }
    k.set(Calendar.MINUTE, 0);
    return k.getTimeInMillis();
  }

  // ---------- vigia: chamado pelo Controle a cada troca de tela ----------
  static void evento(Controle s, AccessibilityEvent e) {
    if (e.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || e.getPackageName() == null) return;
    String p = e.getPackageName().toString();
    String bruto = prefs(s).getString("bloq_apps", "{}");
    if (bruto.length() < 4 || !bruto.contains("\"" + p + "\"")) return;
    JSONObject o = bloqueados(s);
    if (!o.has(p)) return;
    s.performGlobalAction(Controle.GLOBAL_ACTION_HOME);
    long agora = System.currentTimeMillis();
    if (agora - ultimaPiada > 20000) {
      ultimaPiada = agora;
      String frase = PIADAS[piada++ % PIADAS.length] + " Libera às " + hora(o.optLong(p)) + ".";
      Proativo.notificar(s, 6060, "ULTRON: " + nome(s, p) + " bloqueado", frase, new Intent(s, MainActivity.class));
      Proativo.dizer(s, frase, () -> { });
    }
  }

  // ---------- tempo de tela ----------
  private static boolean temAcessoAoUso(Context c) {
    AppOpsManager ops = (AppOpsManager) c.getSystemService(Context.APP_OPS_SERVICE);
    if (ops == null) return false;
    @SuppressWarnings("deprecation")
    int modo = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.getPackageName());
    return modo == AppOpsManager.MODE_ALLOWED;
  }

  private static String tempoDeTela(Context c, Matcher m) {
    if (!temAcessoAoUso(c)) {
      try {
        c.startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
      } catch (Exception ignorado) {
        // sem a tela
      }
      return "Preciso do Acesso ao uso para medir seu tempo de tela, chefe. Abri a tela: ative o ULTRON e me pergunte de novo.";
    }
    String periodo = m.group(1) != null ? m.group(1) : m.group(3) != null ? m.group(3) : m.group(5);
    boolean semana = periodo != null && periodo.contains("semana");
    String appPedido = m.group(4);
    Calendar k = Calendar.getInstance();
    k.set(Calendar.HOUR_OF_DAY, 0);
    k.set(Calendar.MINUTE, 0);
    k.set(Calendar.SECOND, 0);
    if (semana) k.add(Calendar.DAY_OF_MONTH, -6);
    UsageStatsManager um = (UsageStatsManager) c.getSystemService(Context.USAGE_STATS_SERVICE);
    Map<String, UsageStats> uso = um.queryAndAggregateUsageStats(k.getTimeInMillis(), System.currentTimeMillis());
    List<Object[]> lista = new ArrayList<>();
    long total = 0;
    for (Map.Entry<String, UsageStats> e : uso.entrySet()) {
      long ms = e.getValue().getTotalTimeInForeground();
      String p = e.getKey();
      if (ms < 60000 || ehTelaInicial(c, p)) continue;
      total += ms;
      lista.add(new Object[]{p, ms});
    }
    lista.sort((a, b) -> Long.compare((long) b[1], (long) a[1]));
    String quando = semana ? "nos últimos 7 dias" : "hoje";
    if (appPedido != null) {
      String p = acharApp(c, appPedido);
      if (p == null) return "Não achei o app " + appPedido + ", chefe.";
      long ms = 0;
      for (Object[] x : lista) if (x[0].equals(p)) ms = (long) x[1];
      return "Você passou " + duracao(ms) + " no " + nome(c, p) + " " + quando + ", chefe.";
    }
    if (lista.isEmpty()) return "Quase nada de tela " + quando + ", chefe. Milagre.";
    int n = Math.min(5, lista.size());
    long maior = (long) lista.get(0)[1];
    Grafico.Dados d = new Grafico.Dados();
    d.titulo = "TEMPO DE TELA · " + (semana ? "7 DIAS" : "HOJE");
    d.tipo = Grafico.BARRAS;
    d.rotulos = new String[n];
    d.valores = new float[n];
    d.textos = new String[n];
    d.alerta = new boolean[n];
    List<String> falados = new ArrayList<>();
    for (int i = 0; i < n; i++) {
      String p = (String) lista.get(i)[0];
      long ms = (long) lista.get(i)[1];
      d.rotulos[i] = nome(c, p).toUpperCase(Locale.ROOT);
      d.valores[i] = ms / (float) maior;
      d.textos[i] = duracao(ms);
      d.alerta[i] = ms > (semana ? 7 : 1) * 2 * 3600000L; // mais de 2 h por dia
      if (i < 3) falados.add(nome(c, p) + " " + duracao(ms));
    }
    Grafico.pendente = d;
    String r = "Tempo de tela " + quando + ": " + duracao(total) + ". Quem mais comeu seu tempo: " + String.join(", ", falados) + ".";
    if (total > (semana ? 7 : 1) * 6 * 3600000L) r += " Isso é muito, chefe. Quer que eu bloqueie algum?";
    return r;
  }

  private static boolean ehTelaInicial(Context c, String p) {
    if (p.equals(c.getPackageName()) || p.equals("com.android.systemui") || p.contains("launcher") || p.equals("com.miui.home")) return true;
    Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
    ResolveInfo r = c.getPackageManager().resolveActivity(i, 0);
    return r != null && r.activityInfo != null && p.equals(r.activityInfo.packageName);
  }

  // ---------- utilidades ----------
  /** Acha o pacote de um app instalado pelo nome falado ("insta" acha o Instagram). */
  static String acharApp(Context c, String falado) {
    // sem espaços: "tik tok" acha o TikTok, "you tube" acha o YouTube
    String alvo = Controle.chave(falado).replaceAll("^(o|a|do|da|app|aplicativo) ", "").replace(" ", "").trim();
    if (alvo.isEmpty()) return null;
    PackageManager pm = c.getPackageManager();
    String melhor = null;
    int nota = 0;
    for (ResolveInfo r : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)) {
      String p = r.activityInfo.packageName;
      String nome = Controle.chave(r.loadLabel(pm).toString()).replace(" ", "");
      int n = nome.equals(alvo) ? 3 : nome.startsWith(alvo) || alvo.startsWith(nome) ? 2 : nome.contains(alvo) ? 1 : 0;
      if (n > nota) {
        nota = n;
        melhor = p;
      }
    }
    if (nota == 1 && alvo.length() < 5) return null; // "som", "luz": palavra curta demais para adivinhar o app
    return melhor;
  }

  static String nome(Context c, String pacote) {
    try {
      PackageManager pm = c.getPackageManager();
      return pm.getApplicationLabel(pm.getApplicationInfo(pacote, 0)).toString();
    } catch (Exception e) {
      return pacote;
    }
  }

  private static String hora(long ms) {
    Calendar k = Calendar.getInstance();
    k.setTimeInMillis(ms);
    Calendar hoje = Calendar.getInstance();
    String h = String.format(Locale.ROOT, "%d:%02d", k.get(Calendar.HOUR_OF_DAY), k.get(Calendar.MINUTE));
    return k.get(Calendar.DAY_OF_YEAR) == hoje.get(Calendar.DAY_OF_YEAR) ? "às " + h : "amanhã às " + h;
  }

  static String duracao(long ms) {
    long min = ms / 60000;
    if (min < 60) return min + " min";
    return (min / 60) + "h" + (min % 60 > 0 ? String.format(Locale.ROOT, "%02d", min % 60) : "");
  }
}
