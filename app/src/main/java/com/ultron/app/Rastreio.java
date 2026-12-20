package com.ultron.app;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// RASTREADOR DE ENCOMENDAS: pega sozinho os códigos de rastreio que chegam nas notificações (SMS, WhatsApp, e-mail,
// apps de loja) e acompanha a entrega a cada 2 horas. Só avisa quando muda algo que importa: postado, em trânsito,
// saiu para entrega (esse ele fala em voz), entregue, ou problema (taxa, devolução, tentativa sem sucesso).
// "Rastreia NL123456789BR", "minhas encomendas", "como está a encomenda da Shopee?", "esquece a encomenda X",
// "limpa as encomendas entregues". Consulta pelo LinkeTrack (Correios) e, se não achar, pesquisa pelo Gemini.
public class Rastreio {
  private static final String CHECAR = "com.ultron.app.RASTREIO_CHECAR";
  // padrão dos Correios: 2 letras + 9 números + 2 letras (ex.: NL123456789BR, LB123456789HK)
  private static final Pattern CORREIOS = Pattern.compile("\\b([A-Z]{2}\\d{9}[A-Z]{2})\\b");
  // outros (Shopee, Mercado Livre, Jadlog, AliExpress): só quando vem escrito "rastreio/rastreamento/tracking"
  private static final Pattern OUTRO = Pattern.compile("(?i)(?:c[oó]digo de rastre\\w*|rastreamento|rastreio|tracking(?: number)?)"
      + "[^A-Za-z0-9]{1,6}([A-Z0-9]{10,30})\\b");
  private static final String U = "^(?:(?:ultron|jarvis)[,\\s]+)?(?:por favor[,\\s]+)?";
  private static final Pattern RASTREIA = Pattern.compile(U + "(?:rastreia|rastreie|acompanha|acompanhe|segue|siga) (?:a encomenda |o pacote |o codigo )?([a-z0-9 ]{10,40})[.!]*$");
  private static final Pattern LISTA = Pattern.compile("\\b(?:minhas encomendas|meus pacotes|minhas entregas|cade (?:minha|a) encomenda|"
      + "como (?:esta|ta) (?:a |minha )?(?:encomenda|entrega|pacote)(?: d[aoe] (.+?))?)\\b[?.!]*");
  private static final Pattern ESQUECER = Pattern.compile(U + "(?:esquece|apaga|para de rastrear|para de acompanhar) (?:a encomenda |o pacote |o codigo )?(.+?)[.!]*$");
  private static final Pattern LIMPAR = Pattern.compile(U + "(?:limpa|apaga|tira) (?:as )?encomendas entregues[.!]*$");

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("jarvis", Context.MODE_PRIVATE);
  }

  private static JSONObject lista(Context c) {
    try {
      return new JSONObject(prefs(c).getString("rastreios", "{}"));
    } catch (Exception e) {
      return new JSONObject();
    }
  }

  private static void salvar(Context c, JSONObject o) {
    prefs(c).edit().putString("rastreios", o.toString()).apply();
  }

  // ---------- pega códigos nas notificações (chamado pelo AvisoService) ----------
  static void notar(Context c, String app, String quem, String texto) {
    try {
      String tudo = quem + " " + texto;
      List<String> achados = new ArrayList<>();
      Matcher m = CORREIOS.matcher(tudo);
      while (m.find()) achados.add(m.group(1));
      m = OUTRO.matcher(tudo);
      while (m.find()) if (m.group(1).matches(".*\\d.*") && !achados.contains(m.group(1))) achados.add(m.group(1));
      if (achados.isEmpty()) return;
      JSONObject o = lista(c);
      boolean novo = false;
      for (String cod : achados) {
        if (o.has(cod)) continue;
        o.put(cod, new JSONObject().put("loja", Bloqueio.nome(c, app) + (quem.isEmpty() ? "" : " · " + quem))
            .put("status", "aguardando primeira consulta").put("desde", System.currentTimeMillis()));
        novo = true;
      }
      if (!novo) return;
      salvar(c, o);
      agendar(c);
      Proativo.notificar(c, 6464, "Rastreando encomenda", "Achei o código " + String.join(", ", achados)
          + ". Te aviso quando sair para entrega.", new Intent(c, MainActivity.class));
    } catch (Exception ignorado) {
      // nunca derruba as notificações
    }
  }

  // ---------- comandos ----------
  static String comando(Context c, String fala) {
    String t = Abridor.normalizar(fala.trim());
    Matcher m;
    if (LIMPAR.matcher(t).find()) {
      JSONObject o = lista(c);
      int n = 0;
      for (Iterator<String> it = o.keys(); it.hasNext(); ) {
        if (o.optJSONObject(it.next()).optBoolean("entregue")) {
          it.remove();
          n++;
        }
      }
      salvar(c, o);
      return n == 0 ? "Nenhuma encomenda entregue para limpar." : "Tirei " + n + " encomenda" + (n > 1 ? "s" : "") + " entregue" + (n > 1 ? "s" : "") + " da lista.";
    }
    if ((m = RASTREIA.matcher(t)).find()) {
      String cod = m.group(1).replace(" ", "").toUpperCase(Locale.ROOT);
      if (!cod.matches(".*\\d.*") || cod.length() < 10) return null;
      JSONObject o = lista(c);
      try {
        if (!o.has(cod)) o.put(cod, new JSONObject().put("loja", "você pediu").put("status", "aguardando primeira consulta")
            .put("desde", System.currentTimeMillis()));
      } catch (Exception ignorado) {
        // segue
      }
      salvar(c, o);
      agendar(c);
      String r = Ambiente.foraDaTela(() -> atualizar(c, cod, false), 25000);
      return r != null ? r : "Código " + cod + " anotado. Ainda não consegui consultar; tento de novo em 2 horas e te aviso.";
    }
    if ((m = ESQUECER.matcher(t)).find() && (t.contains("encomenda") || t.contains("pacote") || t.contains("codigo") || t.contains("rastre"))) {
      JSONObject o = lista(c);
      String alvo = m.group(1).replace(" ", "").toUpperCase(Locale.ROOT);
      for (Iterator<String> it = o.keys(); it.hasNext(); ) {
        String k = it.next();
        String loja = Abridor.normalizar(o.optJSONObject(k).optString("loja"));
        if (k.contains(alvo) || loja.contains(m.group(1).trim())) {
          it.remove();
          salvar(c, o);
          return "Parei de acompanhar a encomenda " + k + ".";
        }
      }
      return "Não achei essa encomenda na lista.";
    }
    if ((m = LISTA.matcher(t)).find()) {
      JSONObject o = lista(c);
      if (o.length() == 0) return "Nenhuma encomenda sendo acompanhada. Quando chegar um código de rastreio nas suas mensagens, eu pego sozinho.";
      String filtro = m.group(1);
      StringBuilder sb = new StringBuilder();
      int n = 0;
      for (Iterator<String> it = o.keys(); it.hasNext(); ) {
        String k = it.next();
        JSONObject e = o.optJSONObject(k);
        if (filtro != null && !Abridor.normalizar(e.optString("loja")).contains(filtro.trim())) continue;
        if (sb.length() > 0) sb.append(" ");
        sb.append(e.optString("loja")).append(" (").append(k).append("): ").append(e.optString("status")).append(".");
        n++;
      }
      return n == 0 ? "Não achei encomenda de " + filtro + "." : sb.toString();
    }
    return null;
  }

  // ---------- consulta ----------
  /** Consulta um código e avisa se mudou. Devolve a frase do status atual. */
  static String atualizar(Context c, String cod, boolean avisar) {
    String status = linketrack(cod);
    if (status == null) status = pesquisar(c, cod);
    if (status == null) return null;
    JSONObject o = lista(c);
    JSONObject e = o.optJSONObject(cod);
    if (e == null) return null;
    String antes = e.optString("status");
    String n = Abridor.normalizar(status);
    boolean entregue = n.contains("entregue ao destinatario") || n.contains("objeto entregue") || n.matches(".*\\bentregue\\b.*") && !n.contains("nao entregue");
    boolean saiu = n.contains("saiu para entrega");
    boolean problema = n.matches(".*\\b(tributad|taxa|pagamento pendente|devolvid|devolucao|nao entregue|tentativa|aguardando retirada|extravi).*");
    try {
      e.put("status", status).put("checado", System.currentTimeMillis()).put("entregue", entregue);
      o.put(cod, e);
    } catch (Exception ignorado) {
      // segue
    }
    salvar(c, o);
    if (avisar && !status.equals(antes)) {
      String loja = e.optString("loja");
      String frase = saiu ? "Saiu para entrega: sua encomenda de " + loja + " chega hoje."
          : entregue ? "Encomenda de " + loja + " entregue."
          : problema ? "Atenção na encomenda de " + loja + ": " + status
          : "Encomenda de " + loja + ": " + status;
      Proativo.notificar(c, 6465 + Math.abs(cod.hashCode() % 30), "Encomenda " + cod, frase, new Intent(c, MainActivity.class));
      if (saiu || problema) Proativo.dizer(c, frase, () -> { });
    }
    return "Encomenda " + cod + ": " + status;
  }

  /** LinkeTrack: consulta pública dos Correios. */
  private static String linketrack(String cod) {
    if (!cod.matches("[A-Z]{2}\\d{9}[A-Z]{2}")) return null;
    try {
      HttpURLConnection h = (HttpURLConnection) new URL("https://api.linketrack.com/track/json?user=teste&token="
          + "1abcd00b2731640e886fb41a8a9671ad1434c599dbaa0a0de9a5aa619f29a83f&codigo=" + cod).openConnection();
      h.setConnectTimeout(8000);
      h.setReadTimeout(12000);
      h.setRequestProperty("User-Agent", "ULTRON");
      if (h.getResponseCode() != 200) return null;
      InputStream in = h.getInputStream();
      ByteArrayOutputStream bo = new ByteArrayOutputStream();
      byte[] b = new byte[8192];
      int k;
      while ((k = in.read(b)) > 0) bo.write(b, 0, k);
      JSONObject j = new JSONObject(bo.toString("UTF-8"));
      JSONArray ev = j.optJSONArray("eventos");
      if (ev == null || ev.length() == 0) return null;
      JSONObject u = ev.getJSONObject(0);
      String s = u.optString("status");
      String local = u.optString("local");
      String data = u.optString("data") + " " + u.optString("hora");
      return s + (local.isEmpty() ? "" : " (" + local.trim() + ")") + ", em " + data.trim();
    } catch (Exception e) {
      return null;
    }
  }

  /** Plano B: pede ao Gemini, com pesquisa no Google, o último status do código. */
  private static String pesquisar(Context c, String cod) {
    String chave = prefs(c).getString("chave", "");
    if (chave.isEmpty()) return null;
    String r = Agente.pesquisar(chave, "Qual o último status de rastreamento do código " + cod
        + "? Responda só o status e a data, em uma frase curta. Se não encontrar, responda exatamente: NAO_ACHEI");
    if (r == null || r.contains("NAO_ACHEI") || r.length() > 220 || r.toLowerCase(Locale.ROOT).contains("não consegui")) return null;
    return r.trim();
  }

  // ---------- a cada 2 horas ----------
  static void agendar(Context c) {
    AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
    if (am == null) return;
    PendingIntent p = PendingIntent.getBroadcast(c, 6466, new Intent(c, Checar.class).setAction(CHECAR),
        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    am.cancel(p);
    boolean tem = false;
    JSONObject o = lista(c);
    for (Iterator<String> it = o.keys(); it.hasNext(); ) if (!o.optJSONObject(it.next()).optBoolean("entregue")) tem = true;
    if (!tem) return;
    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + 2 * 3600000L, p);
  }

  public static class Checar extends BroadcastReceiver {
    @Override
    public void onReceive(Context contexto, Intent i) {
      final Context c = contexto.getApplicationContext();
      final PendingResult fim = goAsync();
      new Thread(() -> {
        try {
          JSONObject o = lista(c);
          long agora = System.currentTimeMillis();
          List<String> codigos = new ArrayList<>();
          for (Iterator<String> it = o.keys(); it.hasNext(); ) {
            String k = it.next();
            JSONObject e = o.optJSONObject(k);
            if (e.optBoolean("entregue")) continue;
            if (agora - e.optLong("desde") > 60L * 86400000L) continue; // mais de 60 dias: desiste
            codigos.add(k);
          }
          for (String k : codigos) atualizar(c, k, true);
        } finally {
          agendar(c);
          fim.finish();
        }
      }).start();
    }
  }
}
