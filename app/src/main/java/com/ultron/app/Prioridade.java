package com.ultron.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// MODO PRIORIDADE: com ele ligado, o assistente só anuncia as mensagens de quem você escolheu. As outras continuam
// chegando normalmente no celular, mas ele fica calado. A pessoa prioritária fura até o modo silencioso e o vibrar
// (só não fala durante ligação).
// "Liga o modo prioridade", "modo prioridade com a Maria", "adiciona o Pedro na prioridade", "tira a Maria da prioridade",
// "quem está na prioridade", "desliga o modo prioridade".
public class Prioridade {
  private static final String U = "^(?:(?:ultron|jarvis)[,\\s]+)?(?:por favor[,\\s]+)?";
  private static final Pattern COM = Pattern.compile(U + "(?:liga|ativa|ligar|ativar)?\\s*(?:o )?modo prioridade (?:com|so com|para|pra|pro) (?:o |a )?(.+?)[.!]*$");
  private static final Pattern LIGAR = Pattern.compile(U + "(liga|ative|ativa|ligar|desliga|desative|desativa|desligar)(?: o)? modo prioridade[.!]*$|"
      + U + "modo prioridade (ligado|desligado|on|off)[.!]*$");
  private static final Pattern ADD = Pattern.compile(U + "(?:adiciona|adicione|coloca|coloque|poe|bota|inclui|inclua) (?:o |a )?(.+?) "
      + "(?:na|nas|como) (?:lista de )?prioridades?[.!]*$");
  private static final Pattern TIRAR = Pattern.compile(U + "(?:tira|tire|remove|remova|retira|retire) (?:o |a )?(.+?) (?:da|das) (?:lista de )?prioridades?[.!]*$");
  private static final Pattern QUEM = Pattern.compile("\\b(quem (?:esta|ta|e) (?:na|minha) prioridade|lista de prioridade|quem e prioridade)\\b");

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("jarvis", Context.MODE_PRIVATE);
  }

  static boolean ativo(Context c) {
    return prefs(c).getBoolean("prioridade_ativo", false);
  }

  private static List<String> lista(Context c) {
    List<String> l = new ArrayList<>();
    try {
      JSONArray a = new JSONArray(prefs(c).getString("prioridade_lista", "[]"));
      for (int i = 0; i < a.length(); i++) l.add(a.getString(i));
    } catch (Exception ignorado) {
    }
    return l;
  }

  private static void salvar(Context c, List<String> l) {
    prefs(c).edit().putString("prioridade_lista", new JSONArray(l).toString()).apply();
  }

  /** O remetente (título da notificação) é alguém da lista? Aceita "Maria", "Maria (3 mensagens)", "Grupo: Maria". */
  static boolean eh(Context c, String quem) {
    String q = " " + Abridor.normalizar(quem).replaceAll("[^a-z0-9 ]", " ").replaceAll("\\s+", " ").trim() + " ";
    for (String p : lista(c)) if (q.contains(" " + p + " ")) return true;
    return false;
  }

  /** Separa "a Maria e o Pedro" em nomes. */
  private static List<String> nomes(String s) {
    List<String> r = new ArrayList<>();
    for (String n : s.split("\\s*(?:,|\\be\\b)\\s*")) {
      n = n.replaceFirst("^(?:o|a|os|as|minha|meu)\\s+", "").replaceAll("[^a-z0-9 ]", " ").replaceAll("\\s+", " ").trim();
      if (n.length() >= 2 && !r.contains(n)) r.add(n);
    }
    return r;
  }

  static String comando(Context c, String fala) {
    String t = Abridor.normalizar(fala.trim());
    Matcher m = COM.matcher(t);
    if (m.find()) {
      List<String> n = nomes(m.group(1));
      if (n.isEmpty()) return "Com quem?";
      salvar(c, n);
      prefs(c).edit().putBoolean("prioridade_ativo", true).apply();
      return "Modo prioridade ligado. Só anuncio as mensagens de " + juntar(n) + ", até no silencioso. O resto chega quieto.";
    }
    m = ADD.matcher(t);
    if (m.find()) {
      List<String> l = lista(c);
      List<String> n = nomes(m.group(1));
      for (String x : n) if (!l.contains(x)) l.add(x);
      salvar(c, l);
      return juntar(n) + (n.size() == 1 ? " está" : " estão") + " na prioridade." + (ativo(c) ? "" : " Diga \"liga o modo prioridade\" para valer.");
    }
    m = TIRAR.matcher(t);
    if (m.find()) {
      List<String> l = lista(c);
      List<String> n = nomes(m.group(1));
      l.removeAll(n);
      salvar(c, l);
      if (l.isEmpty() && ativo(c)) {
        prefs(c).edit().putBoolean("prioridade_ativo", false).apply();
        return "Tirei. A lista ficou vazia, então desliguei o modo prioridade.";
      }
      return "Tirei " + juntar(n) + " da prioridade.";
    }
    if (QUEM.matcher(t).find()) {
      List<String> l = lista(c);
      return l.isEmpty() ? "Ninguém na prioridade ainda. Diga \"modo prioridade com\" e o nome."
          : "Na prioridade: " + juntar(l) + ". Modo " + (ativo(c) ? "ligado." : "desligado.");
    }
    m = LIGAR.matcher(t);
    if (m.find()) {
      String v = m.group(1) != null ? m.group(1) : m.group(2);
      boolean ligar = v.matches("liga|ative|ativa|ligar|ligado|on");
      if (ligar && lista(c).isEmpty()) return "Primeiro me diga quem é prioridade: \"modo prioridade com\" e o nome.";
      prefs(c).edit().putBoolean("prioridade_ativo", ligar).apply();
      return ligar ? "Modo prioridade ligado. Só anuncio " + juntar(lista(c)) + "."
          : "Modo prioridade desligado. Volto a anunciar todo mundo.";
    }
    return null;
  }

  private static String juntar(List<String> l) {
    List<String> b = new ArrayList<>();
    for (String s : l) b.add(s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1));
    if (b.size() <= 1) return b.isEmpty() ? "" : b.get(0);
    return String.join(", ", b.subList(0, b.size() - 1)) + " e " + b.get(b.size() - 1);
  }
}
