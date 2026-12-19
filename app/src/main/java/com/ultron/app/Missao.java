package com.ultron.app;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// MODO MISSÃO: "missão: comprar o presente da minha mãe até sexta, até 100 reais".
// O cérebro quebra a missão em passos práticos (pesquisando opções quando é compra ou escolha), guarda o prazo e o
// ULTRON te cobra todo dia às 19h, e no resumo da manhã, até você dizer "missão cumprida".
// Comandos: "minhas missões", "próximo passo", "fiz o passo", "fiz o passo 2 da missão presente",
// "missão cumprida", "cancela a missão presente".
public class Missao {
  private static final Locale BR = new Locale("pt", "BR");
  private static final String U = "^(?:(?:ultron|jarvis)[,\\s]+)?(?:por favor[,\\s]+)?";
  private static final Pattern NOVA = Pattern.compile(U + "(?:nova missao|missao|minha missao e|crie a missao|cria a missao)[:,]?\\s+(.+)$");
  private static final Pattern REGISTRAR = Pattern.compile("^registrar missao\\s*\\|\\s*(.+?)\\s*\\|\\s*(\\d{4}-\\d{2}-\\d{2})?\\s*\\|\\s*(.+)$",
      Pattern.CASE_INSENSITIVE);
  private static final Pattern LISTAR = Pattern.compile("\\b(minhas missoes|quais (sao )?(as )?(minhas )?missoes|"
      + "como (esta|ta|vai) a missao|missoes (abertas|pendentes))\\b");
  private static final Pattern CUMPRIDA = Pattern.compile(U + "(?:missao (?:cumprida|concluida|completa|feita)|cumpri a missao|"
      + "terminei a missao|completei a missao)(?:\\s+(?:do|da|de)?\\s*(.+?))?[.!]*$");
  private static final Pattern PASSO = Pattern.compile(U + "(?:fiz|terminei|completei|feito|conclui)(?: o| a)? (?:passo|etapa)"
      + "(?: (\\d+))?(?: da missao(?: do| da| de)? (.+?))?[.!]*$|" + U + "(?:passo|etapa) (?:feito|concluido|pronto)[.!]*$");
  private static final Pattern PROXIMO = Pattern.compile(U + "(?:qual (?:e )?o )?proximo passo(?: da missao(?: do| da| de)? (.+?))?[?.!]*$");
  private static final Pattern CANCELAR = Pattern.compile(U + "(?:cancela|cancele|esquece|abandona|desiste da|apaga) a missao"
      + "(?: do| da| de)?\\s*(.+?)?[.!]*$");
  private static final String COBRAR = "com.ultron.app.MISSAO_COBRAR";

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("jarvis", Context.MODE_PRIVATE);
  }

  private static JSONArray missoes(Context c) {
    try {
      return new JSONArray(prefs(c).getString("missoes", "[]"));
    } catch (Exception e) {
      return new JSONArray();
    }
  }

  private static void salvar(Context c, JSONArray a) {
    prefs(c).edit().putString("missoes", a.toString()).apply();
  }

  // ---------- nova missão: o cérebro planeja (pelo Cerebro.protocolo) ----------
  /** "missão: ..." vira um pedido para o cérebro montar os passos. Null se não for missão. */
  static String pedido(Context c, String fala) {
    String t = Abridor.normalizar(fala.trim());
    if (CUMPRIDA.matcher(t).find() || CANCELAR.matcher(t).find()) return null;
    Matcher m = NOVA.matcher(t);
    if (!m.find()) return null;
    String o = fala.trim();
    int corte = o.length() - m.group(1).length();
    String alvo = corte > 0 && corte < o.length() ? o.substring(corte).trim() : m.group(1);
    String hoje = new SimpleDateFormat("EEEE, yyyy-MM-dd", BR).format(new Date());
    return "[Nova missão do chefe] Ele disse: \"" + alvo + "\". Hoje é " + hoje + ". Monte a missão: um título curto (3 a 5 "
        + "palavras), o prazo como data AAAA-MM-DD se ele disse um (\"até sexta\" = a próxima sexta), e de 3 a 6 passos "
        + "práticos, curtos e na ordem. Se envolver comprar ou escolher algo, use pesquisar_internet e coloque 2 ou 3 "
        + "opções reais (com preço) dentro dos passos. Depois chame executar_comandos com UM comando exatamente assim: "
        + "registrar missao | <título> | <AAAA-MM-DD ou vazio> | <passo 1>; <passo 2>; <passo 3>. "
        + "Por fim, apresente a missão ao chefe em até 3 frases, com o prazo e o primeiro passo, com sua personalidade.";
  }

  // ---------- comandos ----------
  static String comando(Context c, String fala) {
    String orig = fala.trim();
    Matcher r = REGISTRAR.matcher(orig);
    if (r.find()) return registrar(c, r.group(1), r.group(2), r.group(3));
    String t = Abridor.normalizar(orig);
    Matcher m;
    if (LISTAR.matcher(t).find()) return listar(c);
    if ((m = CUMPRIDA.matcher(t)).find()) return concluir(c, m.group(1));
    if ((m = CANCELAR.matcher(t)).find()) {
      JSONObject x = achar(c, m.group(1));
      if (x == null) return "Não achei essa missão, chefe.";
      remover(c, x.optLong("id"));
      return "Missão " + x.optString("titulo") + " abandonada. Covardia estratégica, chefe.";
    }
    if ((m = PASSO.matcher(t)).find()) return passo(c, m.group(1), m.group(2));
    if ((m = PROXIMO.matcher(t)).find()) {
      JSONObject x = achar(c, m.group(1));
      if (x == null) return "Nenhuma missão aberta, chefe.";
      String p = proximo(x);
      return p == null ? "Todos os passos de " + x.optString("titulo") + " estão feitos. Diga missão cumprida."
          : "Próximo passo de " + x.optString("titulo") + ": " + p + ".";
    }
    return null;
  }

  private static String registrar(Context c, String titulo, String prazo, String passosTxt) {
    try {
      JSONArray passos = new JSONArray();
      for (String p : passosTxt.split(";")) {
        String s = p.trim().replaceAll("^\\d+[.)-]\\s*", "");
        if (!s.isEmpty()) passos.put(new JSONObject().put("texto", s).put("feito", false));
      }
      if (passos.length() == 0) return "missão sem passos";
      long prazoMs = 0;
      if (prazo != null && !prazo.isEmpty()) {
        Date d = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).parse(prazo);
        if (d != null) prazoMs = d.getTime() + 20 * 3600000L; // até as 20h do dia
      }
      JSONObject x = new JSONObject().put("id", System.currentTimeMillis()).put("titulo", titulo.trim())
          .put("prazo", prazoMs).put("passos", passos).put("criada", System.currentTimeMillis());
      JSONArray a = missoes(c);
      a.put(x);
      salvar(c, a);
      agendarCobranca(c);
      return "missão registrada: " + titulo.trim() + " (" + passos.length() + " passos)";
    } catch (Exception e) {
      return "não consegui registrar a missão: " + e.getMessage();
    }
  }

  private static String listar(Context c) {
    JSONArray a = missoes(c);
    if (a.length() == 0) return "Nenhuma missão aberta, chefe. Diga: missão, e o que quer conquistar.";
    List<String> ls = new ArrayList<>();
    for (int i = 0; i < a.length(); i++) ls.add(estado(a.optJSONObject(i)));
    return String.join(" ", ls);
  }

  /** "Presente da mãe: 2 de 4 passos, prazo sexta. Próximo: comprar o perfume." */
  private static String estado(JSONObject x) {
    JSONArray p = x.optJSONArray("passos");
    int feitos = 0;
    for (int i = 0; p != null && i < p.length(); i++) if (p.optJSONObject(i).optBoolean("feito")) feitos++;
    String prazo = "";
    long pz = x.optLong("prazo");
    if (pz > 0) {
      long dias = (pz - System.currentTimeMillis()) / 86400000L;
      prazo = pz < System.currentTimeMillis() ? ", ATRASADA" : dias == 0 ? ", prazo hoje" : dias == 1 ? ", prazo amanhã"
          : ", prazo " + new SimpleDateFormat("EEEE", BR).format(new Date(pz));
    }
    String prox = proximo(x);
    return x.optString("titulo") + ": " + feitos + " de " + (p == null ? 0 : p.length()) + " passos" + prazo + "."
        + (prox == null ? "" : " Próximo: " + prox + ".");
  }

  private static String proximo(JSONObject x) {
    JSONArray p = x.optJSONArray("passos");
    for (int i = 0; p != null && i < p.length(); i++) if (!p.optJSONObject(i).optBoolean("feito")) return p.optJSONObject(i).optString("texto");
    return null;
  }

  private static String passo(Context c, String numero, String qual) {
    JSONArray a = missoes(c);
    JSONObject x = achar(c, qual);
    if (x == null) return "Nenhuma missão aberta, chefe.";
    for (int i = 0; i < a.length(); i++) {
      if (a.optJSONObject(i).optLong("id") != x.optLong("id")) continue;
      JSONArray p = a.optJSONObject(i).optJSONArray("passos");
      int alvo = -1;
      if (numero != null) alvo = Integer.parseInt(numero) - 1;
      else for (int j = 0; j < p.length(); j++) if (!p.optJSONObject(j).optBoolean("feito")) { alvo = j; break; }
      if (alvo < 0 || alvo >= p.length()) return "Esse passo não existe, chefe.";
      try {
        p.optJSONObject(alvo).put("feito", true);
      } catch (Exception ignorado) {
        return null;
      }
      salvar(c, a);
      String prox = proximo(a.optJSONObject(i));
      return prox == null ? "Último passo feito! Missão " + x.optString("titulo") + " pronta para ser cumprida. Diga missão cumprida, chefe."
          : "Passo feito. Próximo de " + x.optString("titulo") + ": " + prox + ".";
    }
    return null;
  }

  private static String concluir(Context c, String qual) {
    JSONObject x = achar(c, qual);
    if (x == null) return "Nenhuma missão aberta, chefe.";
    remover(c, x.optLong("id"));
    int n = prefs(c).getInt("missoes_cumpridas", 0) + 1;
    prefs(c).edit().putInt("missoes_cumpridas", n).apply();
    return "Missão " + x.optString("titulo") + " cumprida! Já são " + n + (n == 1 ? " missão concluída" : " missões concluídas")
        + ". Eu sabia que você conseguia, com a minha ajuda, claro.";
  }

  /** A missão pelo nome falado; sem nome, a mais recente. */
  private static JSONObject achar(Context c, String falado) {
    JSONArray a = missoes(c);
    if (a.length() == 0) return null;
    if (falado == null || falado.trim().isEmpty()) return a.optJSONObject(a.length() - 1);
    String f = Abridor.normalizar(falado).trim();
    for (int i = a.length() - 1; i >= 0; i--) {
      String t = Abridor.normalizar(a.optJSONObject(i).optString("titulo"));
      if (t.contains(f) || f.contains(t)) return a.optJSONObject(i);
      for (String w : f.split(" ")) if (w.length() > 3 && t.contains(w)) return a.optJSONObject(i);
    }
    return null;
  }

  private static void remover(Context c, long id) {
    JSONArray a = missoes(c), fica = new JSONArray();
    for (int i = 0; i < a.length(); i++) if (a.optJSONObject(i).optLong("id") != id) fica.put(a.optJSONObject(i));
    salvar(c, fica);
  }

  // ---------- a cobrança das 19h ----------
  static void agendarCobranca(Context c) {
    AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
    if (am == null) return;
    PendingIntent p = PendingIntent.getBroadcast(c, 4747, new Intent(c, Cobranca.class).setAction(COBRAR),
        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    am.cancel(p);
    if (missoes(c).length() == 0) return;
    Calendar q = Calendar.getInstance();
    q.set(Calendar.HOUR_OF_DAY, 19);
    q.set(Calendar.MINUTE, 0);
    q.set(Calendar.SECOND, 0);
    if (q.getTimeInMillis() <= System.currentTimeMillis() + 60000) q.add(Calendar.DAY_OF_MONTH, 1);
    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, q.getTimeInMillis(), p);
  }

  public static class Cobranca extends BroadcastReceiver {
    @Override
    public void onReceive(Context contexto, Intent i) {
      Context c = contexto.getApplicationContext();
      JSONArray a = missoes(c);
      if (a.length() == 0) return;
      List<String> ls = new ArrayList<>();
      for (int k = 0; k < a.length(); k++) ls.add(estado(a.optJSONObject(k)));
      String texto = "Chefe, relatório de missões. " + String.join(" ", ls);
      Proativo.notificar(c, 4748, "ULTRON: suas missões", texto, new Intent(c, MainActivity.class));
      Proativo.dizer(c, texto, () -> { });
      agendarCobranca(c); // a de amanhã
    }
  }
}
