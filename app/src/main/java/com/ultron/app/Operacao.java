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
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// MISSÃO AUTÔNOMA (operação): você dá um objetivo grande e ele trabalha sozinho todo dia até o prazo.
// "Missão autônoma: chegar a 1000 seguidores no TikTok até março". Todo dia às 9h ele pesquisa o que está funcionando
// agora, analisa os seus relatórios e monta o plano do dia já com o material pronto (roteiro, legenda, horário, mensagem).
// Às 21h cobra o relatório se você não mandou. Toda segunda faz o balanço da semana e muda a estratégia se precisar.
// "Relatório: postei 2 vídeos, um deu 800 views", "plano de hoje", "como está a operação", "material de hoje",
// "encerra a operação".
public class Operacao {
  private static final Locale BR = new Locale("pt", "BR");
  private static final String U = "^(?:(?:ultron|jarvis)[,\\s]+)?(?:por favor[,\\s]+)?";
  private static final Pattern NOVA = Pattern.compile(U + "(?:nova )?(?:missao autonoma|operacao autonoma|objetivo autonomo|"
      + "inicia (?:a |uma )?operacao|comeca (?:a |uma )?operacao|nova operacao|trabalha sozinho (?:para|pra|nisso)|"
      + "assume (?:a |essa )?missao)[:,]?\\s+(.+)$");
  private static final Pattern RELATORIO = Pattern.compile(U + "(?:relatorio|relato|atualizacao)(?! (?:de|do|da) (?:gastos?|financ|despesas?|tela|uso|bateria|rede|delivery))"
      + "(?: da operacao| de hoje| do dia)?[:,]?\\s+(.+)$");
  private static final Pattern PLANO = Pattern.compile("\\b(plano de hoje|plano do dia|o que eu faco hoje (?:na|pela) operacao|tarefas da operacao)\\b");
  private static final Pattern MATERIAL = Pattern.compile("\\b(material de hoje|material do dia|me passa o material|roteiro de hoje)\\b");
  private static final Pattern STATUS = Pattern.compile("\\b(como (?:esta|ta|vai) a operacao|status da operacao|balanco da operacao|"
      + "como esta a missao autonoma)\\b");
  private static final Pattern ENCERRAR = Pattern.compile(U + "(?:encerra|encerre|cancela|cancele|termina|finaliza|para|pare) (?:a )?"
      + "(?:operacao|missao autonoma)[.!]*$");
  private static final String MANHA = "com.ultron.app.OPERACAO_MANHA";
  private static final String NOITE = "com.ultron.app.OPERACAO_NOITE";

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("jarvis", Context.MODE_PRIVATE);
  }

  private static JSONObject atual(Context c) {
    try {
      String s = prefs(c).getString("operacao", "");
      return s.isEmpty() ? null : new JSONObject(s);
    } catch (Exception e) {
      return null;
    }
  }

  private static void salvar(Context c, JSONObject o) {
    prefs(c).edit().putString("operacao", o == null ? "" : o.toString()).apply();
  }

  private static String hoje() {
    return new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(new Date());
  }

  // ---------- comandos ----------
  static String comando(Context c, String fala) {
    String orig = fala.trim();
    String t = Abridor.normalizar(orig);
    Matcher m = NOVA.matcher(t);
    if (m.find()) {
      String chave = prefs(c).getString("chave", "");
      if (chave.isEmpty()) return "Preciso da chave do Gemini para trabalhar sozinho.";
      // o objetivo com as palavras originais (acentos), do ponto em que começa
      String objetivo = orig.length() >= m.group(1).length() ? orig.substring(orig.length() - m.group(1).length()).trim() : m.group(1);
      JSONObject antiga = atual(c);
      try {
        JSONObject o = new JSONObject().put("objetivo", objetivo).put("inicio", hoje()).put("relatorios", new JSONArray())
            .put("planos", new JSONArray());
        salvar(c, o);
      } catch (Exception e) {
        return "Não consegui criar a operação.";
      }
      agendar(c);
      final Context app = c.getApplicationContext();
      new Thread(() -> planejar(app, true)).start();
      return (antiga != null ? "Encerrei a operação anterior. " : "") + "Operação iniciada: " + objetivo
          + ". Estou estudando o terreno e já te passo o primeiro plano. Daqui para frente, todo dia às 9h tem plano novo, "
          + "e às 21h eu cobro o relatório.";
    }
    JSONObject o = atual(c);
    m = RELATORIO.matcher(t);
    if (o != null && m.find()) {
      try {
        String texto = orig.substring(Math.max(0, orig.length() - m.group(1).length())).trim();
        o.getJSONArray("relatorios").put(new JSONObject().put("dia", hoje()).put("texto", texto));
        JSONArray r = o.getJSONArray("relatorios");
        while (r.length() > 40) r.remove(0);
        salvar(c, o);
      } catch (Exception e) {
        return "Não consegui guardar o relatório.";
      }
      return "Relatório anotado. Vou usar isso no plano de amanhã.";
    }
    if (o == null) {
      if (PLANO.matcher(t).find() || STATUS.matcher(t).find() || MATERIAL.matcher(t).find()) {
        return "Não tem operação em andamento. Diga, por exemplo, \"missão autônoma: chegar a mil seguidores no TikTok até março\".";
      }
      return null;
    }
    if (ENCERRAR.matcher(t).find()) {
      salvar(c, null);
      agendar(c);
      return "Operação \"" + o.optString("objetivo") + "\" encerrada. Foram " + dias(o) + " dias e "
          + o.optJSONArray("relatorios").length() + " relatórios.";
    }
    JSONObject plano = ultimoPlano(o);
    if (PLANO.matcher(t).find()) {
      if (plano == null || !hoje().equals(plano.optString("dia"))) {
        final Context app = c.getApplicationContext();
        new Thread(() -> planejar(app, false)).start();
        return "Estou montando o plano de hoje agora. Te passo em instantes.";
      }
      return plano.optString("fala") + " Tarefas: " + tarefas(plano);
    }
    if (MATERIAL.matcher(t).find()) {
      if (plano == null) return "Ainda estou montando o primeiro plano.";
      String mat = plano.optString("material");
      return mat.isEmpty() ? "O plano de hoje não tem material pronto." : mat;
    }
    if (STATUS.matcher(t).find()) {
      return "Operação: " + o.optString("objetivo") + ". Dia " + dias(o) + ", " + o.optJSONArray("relatorios").length()
          + " relatórios. " + (plano == null ? "" : "Estratégia atual: " + plano.optString("estrategia"));
    }
    return null;
  }

  private static int dias(JSONObject o) {
    try {
      Date d = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).parse(o.optString("inicio"));
      return (int) ((System.currentTimeMillis() - d.getTime()) / 86400000L) + 1;
    } catch (Exception e) {
      return 1;
    }
  }

  private static JSONObject ultimoPlano(JSONObject o) {
    JSONArray p = o.optJSONArray("planos");
    return p == null || p.length() == 0 ? null : p.optJSONObject(p.length() - 1);
  }

  private static String tarefas(JSONObject plano) {
    JSONArray a = plano.optJSONArray("tarefas");
    StringBuilder sb = new StringBuilder();
    for (int i = 0; a != null && i < a.length(); i++) sb.append(i + 1).append(") ").append(a.optString(i)).append(" ");
    return sb.toString().trim();
  }

  // ---------- o trabalho autônomo ----------
  /** Pesquisa, analisa os relatórios e monta o plano do dia. Rode fora da tela. */
  static void planejar(Context c, boolean primeiro) {
    JSONObject o = atual(c);
    String chave = prefs(c).getString("chave", "");
    if (o == null || chave.isEmpty()) return;
    try {
      JSONObject ult = ultimoPlano(o);
      if (!primeiro && ult != null && hoje().equals(ult.optString("dia"))) return; // já tem o de hoje
      String objetivo = o.optString("objetivo");
      String data = new SimpleDateFormat("EEEE, d 'de' MMMM 'de' yyyy", BR).format(new Date());
      boolean segunda = Calendar.getInstance().get(Calendar.DAY_OF_WEEK) == Calendar.MONDAY;
      String pesquisa = Agente.pesquisar(chave, "O que está funcionando AGORA (tendências, táticas, dados recentes) para alcançar este objetivo: "
          + objetivo + ". Dê táticas concretas e atuais, com exemplos e números.");
      StringBuilder hist = new StringBuilder();
      JSONArray rel = o.getJSONArray("relatorios");
      for (int i = Math.max(0, rel.length() - 14); i < rel.length(); i++) {
        hist.append("- ").append(rel.getJSONObject(i).optString("dia")).append(": ").append(rel.getJSONObject(i).optString("texto")).append("\n");
      }
      JSONArray planos = o.getJSONArray("planos");
      StringBuilder antes = new StringBuilder();
      for (int i = Math.max(0, planos.length() - 3); i < planos.length(); i++) {
        antes.append("- ").append(planos.getJSONObject(i).optString("dia")).append(": ").append(planos.getJSONObject(i).optString("estrategia"))
            .append(" | ").append(tarefas(planos.getJSONObject(i))).append("\n");
      }
      String sistema = "Você é o estrategista autônomo de um assistente pessoal no estilo Jarvis. O usuário mora no Brasil, usa só um "
          + "celular Android (sem computador) e tem pouco dinheiro para investir. Seu trabalho é fazer o objetivo dele acontecer, "
          + "trabalhando todo dia. Seja concreto: nada de conselho genérico. Cada tarefa deve caber no dia e ser feita pelo celular. "
          + "Entregue o MATERIAL PRONTO para usar (roteiro com falas, legenda com hashtags, texto de mensagem, lista de compras, etc). "
          + "Use os relatórios para ajustar: repita o que deu certo, mude o que não deu. Se não houver relatórios recentes, cobre isso. "
          + "Nunca sugira nada ilegal, enganoso, spam, compra de seguidores ou gasto alto. "
          + "Responda só JSON: {\"fala\": \"resumo do dia para falar em voz alta, até 45 palavras, tom de Jarvis\", "
          + "\"estrategia\": \"a estratégia atual em uma frase\", \"tarefas\": [\"3 a 5 tarefas curtas, com horário quando fizer sentido\"], "
          + "\"material\": \"o material pronto para usar hoje\", \"progresso\": \"avaliação curta do progresso até aqui\"}";
      String pedido = "Hoje é " + data + ". Dia " + dias(o) + " da operação.\nOBJETIVO: " + objetivo
          + (segunda && !primeiro ? "\nHOJE É SEGUNDA: faça também o balanço da semana no campo progresso e decida se muda a estratégia." : "")
          + (primeiro ? "\nÉ O PRIMEIRO DIA: defina a estratégia geral e as primeiras ações." : "")
          + "\nRELATÓRIOS DO USUÁRIO (recentes):\n" + (hist.length() == 0 ? "(nenhum)\n" : hist)
          + "PLANOS ANTERIORES:\n" + (antes.length() == 0 ? "(nenhum)\n" : antes)
          + "PESQUISA DE HOJE:\n" + pesquisa;
      JSONObject p = new JSONObject(Agente.gerar(chave, sistema, pedido, true, 4000));
      p.put("dia", hoje());
      o = atual(c); // pode ter chegado relatório enquanto pensava
      if (o == null) return;
      o.getJSONArray("planos").put(p);
      while (o.getJSONArray("planos").length() > 30) o.getJSONArray("planos").remove(0);
      salvar(c, o);
      String fala = p.optString("fala");
      Proativo.notificar(c, 7000, "Operação · plano do dia", fala + "\n\n" + tarefas(p) + "\n\nMATERIAL:\n" + p.optString("material"),
          new Intent(c, MainActivity.class));
      if (!Fantasma.ativo(c)) Proativo.dizer(c, fala + " O material está na notificação, ou peça \"material de hoje\".", () -> { });
    } catch (Exception e) {
      Proativo.notificar(c, 7000, "Operação", "Não consegui montar o plano de hoje (" + (e.getMessage() == null ? "erro" : e.getMessage())
          + "). Tento de novo mais tarde, ou peça \"plano de hoje\" quando tiver internet.", new Intent(c, MainActivity.class));
    }
  }

  private static void cobrar(Context c) {
    JSONObject o = atual(c);
    if (o == null) return;
    JSONArray r = o.optJSONArray("relatorios");
    if (r != null && r.length() > 0 && hoje().equals(r.optJSONObject(r.length() - 1).optString("dia"))) return;
    String frase = "Hora do relatório da operação. Como foi hoje? Diga \"relatório:\" e o que você fez e os resultados.";
    Proativo.notificar(c, 7002, "Operação · relatório", frase, new Intent(c, MainActivity.class));
    if (!Fantasma.ativo(c)) Proativo.dizer(c, frase, () -> { });
  }

  // ---------- agenda: 9h plano, 21h cobrança ----------
  private static PendingIntent pendente(Context c, String acao, int id) {
    return PendingIntent.getBroadcast(c, id, new Intent(c, Relogio.class).setAction(acao),
        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
  }

  static void agendar(Context c) {
    AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
    if (am == null) return;
    PendingIntent manha = pendente(c, MANHA, 7001), noite = pendente(c, NOITE, 7003);
    am.cancel(manha);
    am.cancel(noite);
    if (atual(c) == null) return;
    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, proxima(9, 0), manha);
    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, proxima(21, 0), noite);
  }

  private static long proxima(int h, int m) {
    Calendar k = Calendar.getInstance();
    k.set(Calendar.HOUR_OF_DAY, h);
    k.set(Calendar.MINUTE, m);
    k.set(Calendar.SECOND, 0);
    if (k.getTimeInMillis() <= System.currentTimeMillis() + 60000) k.add(Calendar.DAY_OF_MONTH, 1);
    return k.getTimeInMillis();
  }

  public static class Relogio extends BroadcastReceiver {
    @Override
    public void onReceive(Context contexto, Intent i) {
      final Context c = contexto.getApplicationContext();
      final String acao = i.getAction() == null ? "" : i.getAction();
      agendar(c); // já deixa o próximo marcado
      // o plano pode levar mais de um minuto (pesquisa + análise): roda solto, o serviço de escuta mantém o app vivo
      new Thread(() -> {
        if (acao.equals(MANHA)) planejar(c, false);
        else if (acao.equals(NOITE)) cobrar(c);
      }).start();
    }
  }
}
