package com.ultron.app;

import java.util.Calendar;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Entende prazos falados (texto já sem acento e em minúsculas) e devolve o momento exato em milissegundos.
// "por 2 horas", "por meia hora", "por 3 dias", "durante uma semana", "ate as 18h", "ate 20:30",
// "ate amanha as 8 da noite", "ate sexta", "ate domingo as 10 da manha", "ate dia 25 as 14h", "ate meia noite",
// "ate meio dia", "pelo resto do dia", "hoje". Java puro, sem Android, para poder ser testado.
public class Prazo {
  private static final Map<String, Integer> NUM = new HashMap<>();
  private static final String[] DIAS = {"domingo", "segunda", "terca", "quarta", "quinta", "sexta", "sabado"};

  static {
    String[] n = {"zero", "um", "dois", "tres", "quatro", "cinco", "seis", "sete", "oito", "nove", "dez", "onze", "doze"};
    for (int i = 0; i < n.length; i++) NUM.put(n[i], i);
    NUM.put("uma", 1);
    NUM.put("duas", 2);
    NUM.put("quinze", 15);
    NUM.put("vinte", 20);
    NUM.put("trinta", 30);
    NUM.put("quarenta", 40);
  }

  private static final String N = "(\\d+|um|uma|dois|duas|tres|quatro|cinco|seis|sete|oito|nove|dez|onze|doze|quinze|vinte|trinta|quarenta|meia)";
  private static final Pattern DURACAO = Pattern.compile("\\b(?:por|durante|pelas? proxim[ao]s?|nos proxim[ao]s|ate|daqui a|uns|umas)\\s+(?:mais\\s+)?(?:uns\\s+|umas\\s+)?" + N
      + "\\s*(minutos?|min|horas?|hrs?|h|dias?|semanas?)\\b(?:\\s+e\\s+meia)?");
  private static final Pattern HORA = Pattern.compile("\\b(?:as|a|ate|pras?|para as)?\\s*(\\d{1,2}|uma|duas|tres|quatro|cinco|seis|sete|oito|nove|dez|onze|doze)"
      + "(?:\\s*(?::|h)\\s*(\\d{2})|\\s*h(?:oras?|rs?)?|\\s+horas?)?(?:\\s+e\\s+(meia|\\d{1,2}))?"
      + "(?:\\s+(?:da|de)\\s+(manha|tarde|noite|madrugada))?\\b");

  /** Momento final, ou -1 se não entendeu prazo nenhum. "agora" = System.currentTimeMillis() (para testes). */
  public static long fim(String t, long agora) {
    t = " " + t.trim() + " ";
    Calendar k = Calendar.getInstance();
    k.setTimeInMillis(agora);
    Matcher m = DURACAO.matcher(t);
    // "até 3 dias" é prazo; mas "até 2 horas" é relógio (14h ou 2h), não duração
    boolean achou = m.find();
    if (achou && m.group().startsWith("ate") && !m.group(2).matches("dias?|semanas?")) achou = false;
    if (achou) {
      double q = m.group(1).equals("meia") ? 0.5 : numero(m.group(1));
      if (t.substring(m.start()).contains(" e meia")) q += 0.5;
      String u = m.group(2);
      long passo = u.startsWith("min") ? 60000L : u.startsWith("h") ? 3600000L : u.startsWith("dia") ? 86400000L : 7 * 86400000L;
      if (m.group(1).equals("meia") && u.startsWith("min")) return agora + 30 * 60000L;
      return agora + (long) (q * passo);
    }
    if (t.contains("resto do dia") || t.matches(".*\\b(?:so |apenas )?hoje\\b.*") && !t.contains("ate")) {
      fimDoDia(k);
      return k.getTimeInMillis();
    }
    if (!t.contains("ate ") && !t.contains("ate as")) return -1;
    String depois = t.substring(t.indexOf("ate ") + 4);
    // dia
    boolean diaDado = false;
    if (depois.matches(".*\\bdepois de amanha\\b.*")) {
      k.add(Calendar.DAY_OF_MONTH, 2);
      diaDado = true;
    } else if (depois.matches(".*\\bamanha\\b.*")) {
      k.add(Calendar.DAY_OF_MONTH, 1);
      diaDado = true;
    } else if (depois.matches(".*\\bhoje\\b.*")) {
      diaDado = true;
    } else {
      Matcher dm = Pattern.compile("\\bdia (\\d{1,2})\\b").matcher(depois);
      if (dm.find()) {
        int d = Integer.parseInt(dm.group(1));
        if (d < k.get(Calendar.DAY_OF_MONTH)) k.add(Calendar.MONTH, 1);
        k.set(Calendar.DAY_OF_MONTH, Math.min(d, k.getActualMaximum(Calendar.DAY_OF_MONTH)));
        diaDado = true;
        depois = depois.replace(dm.group(), " ");
      } else {
        for (int i = 0; i < DIAS.length; i++) {
          if (depois.matches(".*\\b" + DIAS[i] + "(?:-feira| feira)?\\b.*")) {
            int hoje = k.get(Calendar.DAY_OF_WEEK) - 1;
            int soma = (i - hoje + 7) % 7;
            if (soma == 0) soma = 7; // "até sexta" numa sexta = a próxima
            k.add(Calendar.DAY_OF_MONTH, soma);
            diaDado = true;
            break;
          }
        }
      }
    }
    // hora
    if (depois.contains("meia noite")) {
      fimDoDia(k);
      if (!diaDado || k.getTimeInMillis() < agora) k.setTimeInMillis(k.getTimeInMillis());
      return k.getTimeInMillis() + 60000; // 00:00 do dia seguinte
    }
    if (depois.contains("meio dia")) {
      fixar(k, 12, 0);
      if (!diaDado && k.getTimeInMillis() <= agora) k.add(Calendar.DAY_OF_MONTH, 1);
      return k.getTimeInMillis();
    }
    String semDia = depois.replaceAll("\\b(?:depois de amanha|amanha|hoje)\\b", " ")
        .replaceAll("\\b(?:domingo|segunda|terca|quarta|quinta|sexta|sabado)(?:-feira| feira)?\\b", " ");
    Matcher hm = HORA.matcher(semDia);
    while (hm.find()) {
      String h0 = hm.group(1);
      boolean temIndicio = hm.group(2) != null || hm.group(4) != null || semDia.substring(hm.start(), hm.end()).matches(".*\\bh.*")
          || semDia.substring(Math.max(0, hm.start() - 1), hm.end()).matches(".*\\ba(s)?\\s.*|.*\\bate\\s.*|^\\s*\\d.*");
      if (!temIndicio && !h0.matches("\\d+")) continue;
      int h = numero(h0);
      int min = hm.group(2) != null ? Integer.parseInt(hm.group(2))
          : hm.group(3) == null ? 0 : hm.group(3).equals("meia") ? 30 : Integer.parseInt(hm.group(3));
      String periodo = hm.group(4);
      if (h > 23 || min > 59) continue;
      if (periodo != null) {
        if ((periodo.equals("tarde") || periodo.equals("noite")) && h < 12) h += 12;
        if (periodo.equals("noite") && h == 12) h = 0;
      }
      fixar(k, h, min);
      if (!diaDado && k.getTimeInMillis() <= agora) {
        // "até as 8" e já passou das 8: se não disse período e cabe à noite, é hoje às 20h; senão amanhã
        if (periodo == null && h < 12 && agora < k.getTimeInMillis() + 12 * 3600000L) k.add(Calendar.HOUR_OF_DAY, 12);
        else k.add(Calendar.DAY_OF_MONTH, 1);
      }
      return k.getTimeInMillis();
    }
    if (diaDado) { // dia sem hora: até as 7 da manhã daquele dia ("até amanhã" = quando acordar)
      if (depois.matches(".*\\bhoje\\b.*")) fimDoDia(k);
      else fixar(k, 7, 0);
      return k.getTimeInMillis();
    }
    return -1;
  }

  private static void fixar(Calendar k, int h, int m) {
    k.set(Calendar.HOUR_OF_DAY, h);
    k.set(Calendar.MINUTE, m);
    k.set(Calendar.SECOND, 0);
    k.set(Calendar.MILLISECOND, 0);
  }

  private static void fimDoDia(Calendar k) {
    k.set(Calendar.HOUR_OF_DAY, 23);
    k.set(Calendar.MINUTE, 59);
    k.set(Calendar.SECOND, 0);
    k.set(Calendar.MILLISECOND, 0);
  }

  private static int numero(String s) {
    if (s.matches("\\d+")) return Integer.parseInt(s);
    Integer v = NUM.get(s);
    return v == null ? 1 : v;
  }

  /** "amanhã (domingo) às 20:00", "hoje às 18:30", "sexta (26/12) às 07:00". */
  public static String descrever(long ms, long agora) {
    Calendar k = Calendar.getInstance();
    k.setTimeInMillis(ms);
    Calendar h = Calendar.getInstance();
    h.setTimeInMillis(agora);
    String hora = String.format(Locale.ROOT, "%02d:%02d", k.get(Calendar.HOUR_OF_DAY), k.get(Calendar.MINUTE));
    String[] nomes = {"domingo", "segunda", "terça", "quarta", "quinta", "sexta", "sábado"};
    String nome = nomes[k.get(Calendar.DAY_OF_WEEK) - 1];
    Calendar amanha = (Calendar) h.clone();
    amanha.add(Calendar.DAY_OF_MONTH, 1);
    if (mesmoDia(k, h)) return "hoje às " + hora;
    if (mesmoDia(k, amanha)) return "amanhã (" + nome + ") às " + hora;
    return String.format(Locale.ROOT, "%s (%02d/%02d) às %s", nome, k.get(Calendar.DAY_OF_MONTH), k.get(Calendar.MONTH) + 1, hora);
  }

  private static boolean mesmoDia(Calendar a, Calendar b) {
    return a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR);
  }
}
