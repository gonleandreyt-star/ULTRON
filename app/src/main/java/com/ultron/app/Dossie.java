package com.ultron.app;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// INVESTIGAÇÃO PROFUNDA: "investiga a empresa X", "me levanta tudo sobre Y", "dossiê sobre Z".
// Pesquisa no Google por 4 ângulos ao mesmo tempo (o que é, números, reputação e problemas, notícias recentes),
// cruza tudo e entrega um dossiê: um resumo falado e a versão completa na notificação.
// Só informação pública sobre empresas, produtos, lojas, golpes, figuras públicas e assuntos; não investiga pessoas comuns.
// "Lê o dossiê de novo", "último dossiê".
public class Dossie {
  private static final String U = "^(?:(?:ultron|jarvis)[,\\s]+)?(?:por favor[,\\s]+)?";
  private static final Pattern PEDIDO = Pattern.compile(U + "(?:investiga|investigue|faz uma investigacao (?:sobre|de|da|do)|"
      + "faca uma investigacao (?:sobre|de|da|do)|me levanta tudo (?:sobre|de|da|do)|levanta tudo (?:sobre|de|da|do)|"
      + "(?:monta|faz|faca|quero) (?:um )?dossie (?:sobre|de|da|do)|dossie (?:sobre|de|da|do)|"
      + "descobre tudo (?:sobre|de|da|do)|pesquisa a fundo(?: sobre)?) (.+?)[.!?]*$");
  private static final Pattern RELER = Pattern.compile(U + "(?:le|leia|repete|repita|me fala) (?:o )?(?:ultimo )?dossie(?: de novo| novamente)?[.!?]*$|"
      + U + "ultimo dossie[.!?]*$");
  private static volatile boolean ocupado = false;

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("jarvis", Context.MODE_PRIVATE);
  }

  static String comando(Context c, String fala) {
    String t = Abridor.normalizar(fala.trim());
    if (RELER.matcher(t).find()) {
      String d = prefs(c).getString("dossie_texto", "");
      return d.isEmpty() ? "Ainda não fiz nenhum dossiê." : prefs(c).getString("dossie_falado", d);
    }
    Matcher m = PEDIDO.matcher(t);
    if (!m.find()) return null;
    String alvo = m.group(1).replaceFirst("^(?:o |a |os |as |sobre )", "").trim();
    if (alvo.length() < 2) return "Investigar o quê?";
    String chave = prefs(c).getString("chave", "");
    if (chave.isEmpty()) return "Preciso da chave do Gemini para investigar.";
    if (ocupado) return "Já estou no meio de uma investigação. Te aviso quando terminar.";
    ocupado = true;
    final Context app = c.getApplicationContext();
    new Thread(() -> {
      try {
        investigar(app, chave, alvo);
      } finally {
        ocupado = false;
      }
    }).start();
    return "Investigando " + alvo + ". Vou cruzar várias fontes; em um ou dois minutos te passo o dossiê.";
  }

  private static void investigar(Context c, String chave, String alvo) {
    String[] angulos = {
        "O que é \"" + alvo + "\"? Origem, quem está por trás, o que faz, onde atua, desde quando.",
        "Números e fatos verificáveis sobre \"" + alvo + "\": tamanho, faturamento, preços, usuários, CNPJ ou registro, avaliações.",
        "Reputação de \"" + alvo + "\": reclamações (Reclame Aqui, Procon), processos, golpes, polêmicas, pontos fortes e fracos.",
        "Notícias mais recentes sobre \"" + alvo + "\" (últimos meses), com datas."};
    ExecutorService pool = Executors.newFixedThreadPool(4);
    StringBuilder bruto = new StringBuilder();
    try {
      Future<?>[] fs = new Future<?>[angulos.length];
      String[] res = new String[angulos.length];
      for (int i = 0; i < angulos.length; i++) {
        final int k = i;
        fs[i] = pool.submit(() -> res[k] = Agente.pesquisar(chave, angulos[k]));
      }
      for (int i = 0; i < fs.length; i++) {
        try {
          fs[i].get(90, TimeUnit.SECONDS);
        } catch (Exception ignorado) {
          res[i] = "(sem resultado)";
        }
        bruto.append("\n### ").append(angulos[i]).append("\n").append(res[i]);
      }
    } finally {
      pool.shutdownNow();
    }
    String sistema = "Você é o analista de inteligência de um assistente no estilo Jarvis. Monte um dossiê em português do Brasil "
        + "com base SOMENTE nas pesquisas fornecidas. Se o alvo for uma pessoa comum (não famosa, não figura pública), NÃO monte "
        + "dossiê: responda só 'FALADO: Não investigo pessoas comuns, só empresas, produtos, assuntos e figuras públicas.' e nada mais. "
        + "Nunca inclua endereço residencial, telefone pessoal ou dados privados de ninguém. Formato exato:\n"
        + "FALADO: (resumo para ser lido em voz alta, até 90 palavras, direto, com o veredito: confiável, duvidoso ou perigoso, quando fizer sentido)\n"
        + "COMPLETO:\n• Quem/o que é: ...\n• Números: ...\n• Reputação: ...\n• Recente: ...\n• Alertas: ...\n• Veredito: ...\n"
        + "Seja específico, cite números e datas, diga quando as fontes discordam ou quando faltou informação.";
    String saida;
    try {
      saida = Agente.gerar(chave, sistema, "Alvo: " + alvo + "\nPesquisas:\n" + bruto, false, 3000);
    } catch (Exception e) {
      String erro = "Não consegui montar o dossiê sobre " + alvo + " agora. " + (e.getMessage() == null ? "" : e.getMessage());
      Proativo.notificar(c, 6900, "Dossiê", erro, new Intent(c, MainActivity.class));
      return;
    }
    String falado = saida, completo = "";
    int f = saida.indexOf("FALADO:"), k = saida.indexOf("COMPLETO:");
    if (f >= 0) falado = (k > f ? saida.substring(f + 7, k) : saida.substring(f + 7)).trim();
    if (k >= 0) completo = saida.substring(k + 9).trim();
    if (completo.isEmpty()) completo = falado;
    prefs(c).edit().putString("dossie_alvo", alvo).putString("dossie_falado", falado).putString("dossie_texto", completo).apply();
    Proativo.notificar(c, 6900, "Dossiê: " + alvo, falado + "\n\n" + completo, new Intent(c, MainActivity.class));
    if (!Fantasma.ativo(c)) Proativo.dizer(c, "Dossiê pronto sobre " + alvo + ". " + falado, () -> { });
  }
}
