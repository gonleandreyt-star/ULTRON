package com.ultron.app;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import java.util.Calendar;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// PERGUNTA DO DIA: toda noite (21h) o ULTRON faz uma pergunta para te conhecer melhor. Você responde falando com
// ele (pode tocar na notificação: ele pergunta em voz alta e já ouve) e a resposta vira memória dele, que ele usa
// depois nas conversas. "Me faz a pergunta do dia", "pergunta do dia às 22", "desliga a pergunta do dia".
public class Pergunta {
  static final String ACAO = "com.ultron.app.PERGUNTA";
  private static final String HORA_ACAO = "com.ultron.app.PERGUNTA_HORA";
  private static final long VALIDADE = 3 * 60 * 60 * 1000L; // a resposta vale até 3 horas depois da pergunta

  private static final String[] PERGUNTAS = {
      "Qual é a sua comida favorita? Pergunto por motivos estratégicos.",
      "Qual música você nunca pula quando toca?",
      "Se você pudesse morar em qualquer cidade do mundo, qual seria?",
      "Qual é o seu maior objetivo para o ano que vem?",
      "Qual jogo marcou a sua vida?",
      "Que horas você costuma acordar num dia normal?",
      "Qual time você torce? Ou você é dos sensatos que não sofre com futebol?",
      "Qual é o seu filme favorito?",
      "Qual é o seu sonho de consumo? Aquela coisa que você compraria amanhã se pudesse.",
      "O que te deixa irritado rápido? Prometo usar isso só para o bem.",
      "Qual é a sua bebida preferida?",
      "Qual lugar você mais quer conhecer?",
      "Quem é a pessoa mais importante para você?",
      "O que você faz quando quer relaxar?",
      "Qual é a sua série favorita?",
      "Você é mais da manhã ou da madrugada?",
      "Qual habilidade você queria aprender este ano?",
      "Qual é o seu prato que você mesmo sabe fazer bem?",
      "Qual o seu estilo de música para treinar ou trabalhar?",
      "Qual é a data mais importante do ano para você, tirando o seu aniversário?",
      "Quando é o seu aniversário? Preciso me preparar.",
      "Qual é o seu maior orgulho até hoje?",
      "Que tipo de trabalho você gostaria de estar fazendo daqui a cinco anos?",
      "Qual personagem de filme ou jogo mais parece com você?",
      "Você prefere praia ou montanha?",
      "Qual é a sua sobremesa favorita?",
      "Qual canal ou criador você mais assiste?",
      "O que você nunca come de jeito nenhum?",
      "Qual é o seu carro dos sonhos?",
      "Qual mania sua as pessoas mais estranham?",
      "Qual foi a melhor viagem que você já fez?",
      "Que conselho você daria para você mesmo de cinco anos atrás?",
      "O que te motiva a levantar da cama?",
      "Qual cor você mais gosta? Já sei que não é o vermelho, esse é meu.",
      "Qual é o seu animal favorito?",
      "Qual a primeira coisa que você faz no celular quando acorda?",
      "Qual tecnologia você acha que vai mudar o mundo nos próximos anos?",
      "O que você faria com um milhão de reais amanhã?",
      "Qual é o seu lanche de madrugada preferido?",
      "Quem é o seu melhor amigo?",
  };

  private static final String U = "^(?:(?:ultron|jarvis)[,\\s]+)?(?:por favor[,\\s]+)?";
  private static final Pattern FAZER = Pattern.compile(U + "(?:me )?(?:faz|faca|manda|qual (?:e )?a)(?: uma| a)? pergunta(?: do dia)?[?.!]*$|"
      + U + "pergunta do dia[?.!]*$");
  private static final Pattern LIGAR = Pattern.compile(U + "(liga|ativa|desliga|desativa|para|pare|cancela)(?:r)? (?:a )?pergunta do dia[.!]*$");
  private static final Pattern HORA = Pattern.compile(U + "(?:faz |faca |muda )?(?:a )?pergunta do dia (?:para |pras? |as |às )?(\\d{1,2})(?:h| horas?)?(?:\\s*(?:e )?(\\d{2}|meia))?[.!]*$");

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("jarvis", Context.MODE_PRIVATE);
  }

  static boolean ligada(Context c) {
    return prefs(c).getBoolean("perg_ligada", true);
  }

  /** Escolhe a próxima pergunta (sem repetir até acabar a lista) e marca como pendente. */
  static String fazer(Context c) {
    SharedPreferences p = prefs(c);
    int i = p.getInt("perg_indice", 0);
    String q = PERGUNTAS[i % PERGUNTAS.length];
    p.edit().putInt("perg_indice", i + 1).putString("perg_atual", q).putLong("perg_quando", System.currentTimeMillis()).apply();
    return q;
  }

  /** A pergunta que está esperando resposta (ou null). */
  static String pendente(Context c) {
    SharedPreferences p = prefs(c);
    String q = p.getString("perg_atual", "");
    if (q.isEmpty() || System.currentTimeMillis() - p.getLong("perg_quando", 0) > VALIDADE) return null;
    return q;
  }

  /** Chamado pelo Cerebro.protocolo: se há pergunta no ar, a próxima fala vai para o cérebro como possível resposta. */
  static String pedido(Context c, String fala) {
    String q = pendente(c);
    if (q == null) return null;
    String t = Abridor.normalizar(fala.trim());
    if (FAZER.matcher(t).find() || LIGAR.matcher(t).find() || HORA.matcher(t).find()) return null;
    prefs(c).edit().remove("perg_atual").apply(); // só a primeira fala depois da pergunta conta
    return "[Pergunta do dia] Há pouco você perguntou ao chefe: \"" + q + "\". Agora ele disse: \"" + fala.trim() + "\". "
        + "Se isso for a resposta (mesmo curta, tipo 'lasanha'), chame executar_comandos com UM comando exatamente assim: "
        + "lembra que <a resposta como um fato curto em 1ª pessoa do chefe, ex.: minha comida favorita é lasanha>. "
        + "Depois comente a resposta em UMA frase, com sua personalidade, mostrando que vai usar isso. "
        + "Se ele não quiser responder ('passa', 'depois', 'não sei'), só diga que pergunta outro dia. "
        + "Se a fala não tiver nada a ver com a pergunta, ignore a pergunta e atenda o que ele pediu normalmente.";
  }

  // ---------- comandos ----------
  static String comando(Context c, String fala) {
    String t = Abridor.normalizar(fala.trim());
    Matcher m;
    if ((m = HORA.matcher(t)).find()) {
      int h = Integer.parseInt(m.group(1));
      int min = m.group(2) == null ? 0 : m.group(2).equals("meia") ? 30 : Integer.parseInt(m.group(2));
      if (h > 23 || min > 59) return "Essa hora não existe, chefe.";
      prefs(c).edit().putInt("perg_h", h).putInt("perg_m", min).putBoolean("perg_ligada", true).apply();
      agendar(c);
      return String.format("Pergunta do dia passa para as %d:%02d, chefe.", h, min);
    }
    if ((m = LIGAR.matcher(t)).find()) {
      boolean ligar = m.group(1).matches("liga|ativa");
      prefs(c).edit().putBoolean("perg_ligada", ligar).apply();
      agendar(c);
      return ligar ? "Pergunta do dia ligada. Toda noite eu descubro mais um segredo seu, chefe."
          : "Pergunta do dia desligada. Continuo curioso, mas calado.";
    }
    if (FAZER.matcher(t).find()) return fazer(c);
    return null;
  }

  // ---------- horário ----------
  static void agendar(Context c) {
    AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
    if (am == null) return;
    PendingIntent p = PendingIntent.getBroadcast(c, 5050, new Intent(c, Hora.class).setAction(HORA_ACAO),
        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    am.cancel(p);
    if (!ligada(c)) return;
    Calendar q = Calendar.getInstance();
    q.set(Calendar.HOUR_OF_DAY, prefs(c).getInt("perg_h", 21));
    q.set(Calendar.MINUTE, prefs(c).getInt("perg_m", 0));
    q.set(Calendar.SECOND, 0);
    if (q.getTimeInMillis() <= System.currentTimeMillis() + 60000) q.add(Calendar.DAY_OF_MONTH, 1);
    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, q.getTimeInMillis(), p);
  }

  public static class Hora extends BroadcastReceiver {
    @Override
    public void onReceive(Context contexto, Intent i) {
      Context c = contexto.getApplicationContext();
      agendar(c); // já marca a de amanhã
      if (!ligada(c) || Fantasma.ativo(c)) return;
      String q = fazer(c);
      Intent abrir = new Intent(c, MainActivity.class).setAction(ACAO).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
      Proativo.notificar(c, 5051, "ULTRON: pergunta do dia", q + " (toque para responder)", abrir);
      Proativo.dizer(c, "Chefe, pergunta do dia. " + q, () -> { });
    }
  }
}
