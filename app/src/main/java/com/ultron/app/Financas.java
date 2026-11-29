package com.ultron.app;

import android.content.Context;
import android.content.SharedPreferences;

import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Controle de gastos: lê os valores das notificações dos bancos e soma. Tudo fica no celular.
public class Financas {
  private static final Locale BR = new Locale("pt", "BR");
  private static final Pattern VALOR = Pattern.compile("r\\$\\s*([\\d.]+,\\d{2}|\\d+)");
  private static final Pattern ENTRADA = Pattern.compile(
      "\\b(recebid|recebeu|recebimento|entrada|deposit|credito em conta|creditad|estorno|reembolso|salario|cashback)");
  private static final Pattern SAIDA = Pattern.compile(
      "\\b(compra|pagamento|pago|paga |pagou|pix enviado|enviad|enviou|transferencia realizada|debit|saque|boleto|fatura paga|assinatura)");
  private static final Pattern PERGUNTA = Pattern.compile(
      "\\b(quanto (eu )?(gastei|gasto|recebi|entrou|saiu)|meus gastos|minhas financas|maior gasto|gastos (de|do|da|desta|dessa|deste|desse|hoje)|"
      + "entradas (de|do|da|desta|dessa|deste|desse|hoje)|resumo financeiro|(meu )?saldo (do|da|de|deste|desse|desta|dessa|hoje|mes|semana)|como (estao|tao) (as )?minhas financas)\\b");

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("jarvis", Context.MODE_PRIVATE);
  }

  /** Chamado pelo leitor de notificações quando chega aviso de banco. */
  static synchronized void registrar(Context c, String banco, String titulo, String texto) {
    String t = Abridor.normalizar(titulo + " " + texto);
    Matcher m = VALOR.matcher(t);
    if (!m.find()) return;
    long centavos = centavos(m.group(1));
    if (centavos <= 0) return;
    boolean entra = ENTRADA.matcher(t).find();
    boolean sai = SAIDA.matcher(t).find();
    if (entra == sai) return; // sem certeza do tipo: não conta
    String desc = (titulo + ": " + texto).replace('\t', ' ').replace('\n', ' ');
    if (desc.length() > 90) desc = desc.substring(0, 90);
    long agora = System.currentTimeMillis();
    List<String> linhas = linhas(c);
    for (String l : linhas) { // ignora repetição da mesma notificação
      String[] p = l.split("\t", 5);
      if (p.length == 5 && p[4].equals(desc) && agora - Long.parseLong(p[0]) < 10 * 60000L) return;
    }
    linhas.add(agora + "\t" + (entra ? "+" : "-") + "\t" + centavos + "\t" + banco + "\t" + desc);
    long limite = agora - 120L * 24 * 3600000L; // guarda 120 dias
    while (!linhas.isEmpty() && (linhas.size() > 1500 || Long.parseLong(linhas.get(0).split("\t", 2)[0]) < limite)) linhas.remove(0);
    prefs(c).edit().putString("financas", String.join("\n", linhas)).apply();
  }

  private static List<String> linhas(Context c) {
    List<String> l = new ArrayList<>();
    String s = prefs(c).getString("financas", "");
    if (!s.isEmpty()) for (String x : s.split("\n")) if (x.split("\t").length == 5) l.add(x);
    return l;
  }

  private static long centavos(String v) {
    try {
      if (!v.contains(",")) return Long.parseLong(v.replace(".", "")) * 100;
      String[] p = v.replace(".", "").split(",");
      return Long.parseLong(p[0]) * 100 + Long.parseLong(p[1]);
    } catch (Exception e) {
      return 0;
    }
  }

  static String dinheiro(long centavos) {
    return NumberFormat.getCurrencyInstance(BR).format(centavos / 100.0).replace(' ', ' ');
  }

  /** "quanto gastei essa semana?" sem usar o Gemini. Devolve a resposta ou null. */
  static String comando(Context c, String fala) {
    String t = Abridor.normalizar(fala);
    if (!PERGUNTA.matcher(t).find()) return null;
    String periodo = t.contains("hoje") ? "hoje" : t.contains("ontem") ? "ontem" : t.contains("semana") ? "semana"
        : t.contains("30 dias") || t.contains("trinta dias") ? "30dias" : t.contains("tudo") || t.contains("total") ? "tudo" : "mes";
    String tipo = t.matches(".*\\b(recebi|entrou|entradas)\\b.*") ? "entradas"
        : t.matches(".*\\b(gastei|gasto|gastos|saiu)\\b.*") ? "gastos" : "tudo";
    return consultar(c, periodo, tipo);
  }

  /** "Santander, Pix de R$ 1.200,00 enviado para JOAO" vira "JOAO, pelo Santander". */
  private static String onde(String banco, String desc) {
    Matcher m = Pattern.compile("([A-Z][A-Z0-9&'. ]{2,28}[A-Z0-9])").matcher(desc.replaceFirst("^[^:]*: ", ""));
    String local = null;
    while (m.find()) if (!m.group(1).trim().equals("R$") && m.group(1).trim().length() > 2) local = m.group(1).trim();
    return local == null ? banco : local + ", pelo " + banco;
  }

  /** Resumo de um período: hoje, ontem, semana, mes, 30dias, tudo. Tipo: gastos, entradas, tudo. */
  static String consultar(Context c, String periodo, String tipo) {
    Calendar k = Calendar.getInstance();
    k.set(Calendar.HOUR_OF_DAY, 0);
    k.set(Calendar.MINUTE, 0);
    k.set(Calendar.SECOND, 0);
    k.set(Calendar.MILLISECOND, 0);
    long fim = Long.MAX_VALUE;
    String nome;
    switch (periodo == null ? "mes" : periodo) {
      case "hoje": nome = "Hoje"; break;
      case "ontem": fim = k.getTimeInMillis(); k.add(Calendar.DAY_OF_MONTH, -1); nome = "Ontem"; break;
      case "semana": k.setFirstDayOfWeek(Calendar.MONDAY); k.set(Calendar.DAY_OF_WEEK, Calendar.MONDAY); nome = "Nesta semana"; break;
      case "30dias": k.add(Calendar.DAY_OF_MONTH, -30); nome = "Nos últimos 30 dias"; break;
      case "tudo": k.setTimeInMillis(0); nome = "Desde que comecei a anotar"; break;
      default: k.set(Calendar.DAY_OF_MONTH, 1); nome = "Neste mês";
    }
    long inicio = k.getTimeInMillis();
    long gastos = 0, entradas = 0, maior = 0;
    int nGastos = 0, nEntradas = 0;
    String maiorDesc = "";
    for (String l : linhas(c)) {
      String[] p = l.split("\t", 5);
      long quando = Long.parseLong(p[0]);
      if (quando < inicio || quando >= fim) continue;
      long v = Long.parseLong(p[2]);
      if (p[1].equals("+")) {
        entradas += v;
        nEntradas++;
      } else {
        gastos += v;
        nGastos++;
        if (v > maior) {
          maior = v;
          maiorDesc = onde(p[3], p[4]);
        }
      }
    }
    if (nGastos + nEntradas == 0) {
      return nome + " não registrei nenhuma movimentação, chefe. Eu só conto o que chega nas notificações dos bancos "
          + "depois que fui instalado.";
    }
    StringBuilder sb = new StringBuilder(nome).append(": ");
    if (!"entradas".equals(tipo)) sb.append("gastos de ").append(dinheiro(gastos)).append(" em ").append(nGastos)
        .append(nGastos == 1 ? " movimentação" : " movimentações");
    if ("tudo".equals(tipo)) sb.append("; ");
    if (!"gastos".equals(tipo)) sb.append("entradas de ").append(dinheiro(entradas));
    if ("tudo".equals(tipo)) sb.append(". Saldo do período: ").append(entradas - gastos < 0 ? "menos " : "")
        .append(dinheiro(Math.abs(entradas - gastos)));
    if (!"entradas".equals(tipo) && maior > 0) sb.append(". Maior gasto: ").append(dinheiro(maior)).append(" em ").append(maiorDesc);
    return sb.append(".").toString();
  }
}
