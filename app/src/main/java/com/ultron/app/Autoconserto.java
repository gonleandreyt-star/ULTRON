package com.ultron.app;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.regex.Pattern;

// AUTOCONSERTO: quando o ULTRON trava, ele guarda o erro. Na próxima vez que abre, conta o que houve e usa a
// Evolução para corrigir o próprio código sozinho (com o token do GitHub configurado). Trava de segurança: no
// máximo 2 consertos por dia e uma tentativa por erro; "desfaz a última evolução" volta atrás.
// Comandos: "por que você travou?", "se conserta", "liga/desliga o autoconserto".
public class Autoconserto {
  private static final int MAX_DIA = 2;
  private static final String U = "^(?:(?:ultron|jarvis)[,\\s]+)?(?:por favor[,\\s]+)?";
  private static final Pattern PORQUE = Pattern.compile(
      "\\b(por que|porque) (voce )?(travou|fechou|caiu|crashou|parou)|\\bultimo erro\\b|\\bqual (foi )?o erro\\b");
  private static final Pattern CONSERTA = Pattern.compile(U + "(se conserta|se conserte|conserta (voce|esse erro|o erro)|"
      + "corrige (esse erro|o erro|voce)|se corrige|se corrija)[.!]*$");
  private static final Pattern LIGAR = Pattern.compile(U + "(liga|ligue|ativa|ative|desliga|desligue|desativa|desative) "
      + "(o )?(autoconserto|auto conserto|conserto automatico)[.!]*$");
  private static volatile boolean instalado = false;

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("jarvis", Context.MODE_PRIVATE);
  }

  /** Liga a "caixa-preta": guarda qualquer erro que derrubaria o app. Chamado quando o app começa (UltronApp). */
  static void instalar(Context contexto) {
    if (instalado) return;
    instalado = true;
    final Context c = contexto.getApplicationContext();
    final Thread.UncaughtExceptionHandler antes = Thread.getDefaultUncaughtExceptionHandler();
    Thread.setDefaultUncaughtExceptionHandler((thread, erro) -> {
      try {
        StringWriter sw = new StringWriter();
        erro.printStackTrace(new PrintWriter(sw));
        String pilha = resumir(sw.toString());
        String hora = new SimpleDateFormat("dd/MM HH:mm", Locale.ROOT).format(new Date());
        // commit(): o app vai fechar, precisa gravar já
        prefs(c).edit().putString("crash_erro", pilha).putString("crash_hora", hora)
            .putString("crash_onde", thread.getName()).putBoolean("crash_novo", true).commit();
      } catch (Throwable ignorado) {
        // a caixa-preta não pode piorar a queda
      }
      if (antes != null) antes.uncaughtException(thread, erro);
    });
  }

  /** Fica só com o que importa: o erro e as linhas do código do ULTRON (o resto é do Android). */
  private static String resumir(String pilha) {
    StringBuilder sb = new StringBuilder();
    int linhas = 0;
    for (String l : pilha.split("\n")) {
      String x = l.trim();
      boolean nosso = x.contains("com.ultron.app");
      boolean cabeca = !x.startsWith("at ") && !x.startsWith("...");
      if (nosso || cabeca) {
        sb.append(x).append('\n');
        if (++linhas >= 25) break;
      }
    }
    return sb.toString().trim();
  }

  /** Quando o app abre: se travou antes, avisa e (se der) já começa a se consertar. Devolve o que falar, ou null. */
  static String verificar(Context c) {
    SharedPreferences p = prefs(c);
    if (!p.getBoolean("crash_novo", false)) return null;
    p.edit().putBoolean("crash_novo", false).apply();
    String erro = p.getString("crash_erro", "");
    String primeira = erro.split("\n")[0];
    String resumo = "Chefe, eu travei às " + p.getString("crash_hora", "") .replaceFirst("^\\S+ ", "")
        + " por um erro meu: " + simples(primeira) + ".";
    if (!p.getBoolean("autoconserto", true)) return resumo + " Se quiser, diga: se conserta.";
    String motivo = podeConsertar(c, erro);
    if (motivo != null) return resumo + " " + motivo;
    String r = consertar(c, erro);
    return resumo + " " + r;
  }

  private static String podeConsertar(Context c, String erro) {
    SharedPreferences p = prefs(c);
    if (p.getString("github_token", "").isEmpty())
      return "Para eu me consertar sozinho, preciso do token do GitHub. Diga: como configuro a evolução.";
    String hoje = new SimpleDateFormat("yyyyMMdd", Locale.ROOT).format(new Date());
    int vezes = hoje.equals(p.getString("conserto_dia", "")) ? p.getInt("conserto_vezes", 0) : 0;
    if (vezes >= MAX_DIA) return "Já tentei me consertar " + MAX_DIA + " vezes hoje. Amanhã eu tento de novo.";
    String assinatura = Integer.toHexString(erro.split("\n")[0].hashCode());
    if (assinatura.equals(p.getString("conserto_ultimo", "")))
      return "Já tentei consertar esse mesmo erro antes e não resolveu. Se piorou, diga: desfaz a última evolução.";
    return null;
  }

  private static String consertar(Context c, String erro) {
    SharedPreferences p = prefs(c);
    String hoje = new SimpleDateFormat("yyyyMMdd", Locale.ROOT).format(new Date());
    int vezes = hoje.equals(p.getString("conserto_dia", "")) ? p.getInt("conserto_vezes", 0) : 0;
    String pedido = "aprende a corrigir este erro que me fez travar, mudando só o mínimo necessário e sem mexer em "
        + "mais nada (é um conserto, não uma função nova). Erro e onde aconteceu: " + erro.replace('\n', ' ');
    String r = Evolucao.comando(c, pedido);
    if (r == null || !r.startsWith("Entendido")) return r == null ? "Não consegui começar o conserto." : r;
    p.edit().putString("conserto_dia", hoje).putInt("conserto_vezes", vezes + 1)
        .putString("conserto_ultimo", Integer.toHexString(erro.split("\n")[0].hashCode())).apply();
    return "Já estou me consertando: leio meu código, corrijo e me reinstalo. Uns 5 a 10 minutos. Se piorar, diga: "
        + "desfaz a última evolução.";
  }

  /** "java.lang.NullPointerException: Attempt to invoke..." vira algo que dá para falar. */
  private static String simples(String linha) {
    String l = linha.replaceFirst("^[a-zA-Z0-9_.]*\\.([A-Za-z]+(Exception|Error))", "$1");
    if (l.length() > 140) l = l.substring(0, 140) + "…";
    return l;
  }

  // ---------- comandos ----------
  static String comando(Context c, String fala) {
    String t = Abridor.normalizar(fala.trim());
    java.util.regex.Matcher m = LIGAR.matcher(t);
    if (m.find()) {
      boolean ligar = !m.group(1).startsWith("des");
      prefs(c).edit().putBoolean("autoconserto", ligar).apply();
      return ligar ? "Autoconserto ligado. Se eu cair, eu mesmo me levanto, chefe."
          : "Autoconserto desligado. Se eu travar, só aviso.";
    }
    if (PORQUE.matcher(t).find()) {
      String erro = prefs(c).getString("crash_erro", "");
      if (erro.isEmpty()) return "Não tenho registro de nenhuma queda, chefe. Estou impecável.";
      return "A última vez que travei foi em " + prefs(c).getString("crash_hora", "") + ", por: "
          + simples(erro.split("\n")[0]) + ".";
    }
    if (CONSERTA.matcher(t).find()) {
      String erro = prefs(c).getString("crash_erro", "");
      if (erro.isEmpty()) return "Não tenho nenhum erro guardado para consertar, chefe. Se algo estiver estranho, me "
          + "diga o que é com: aprende a, e o que corrigir.";
      String motivo = podeConsertar(c, erro);
      return motivo != null ? motivo : consertar(c, erro);
    }
    return null;
  }
}
