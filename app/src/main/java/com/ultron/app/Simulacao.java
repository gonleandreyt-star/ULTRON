package com.ultron.app;

import android.content.Context;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

// SIMULAÇÕES "E SE": "Ultron, se eu guardar 50 por semana, quando compro um PS5?", "simula meu dinheiro se eu
// cortar o iFood". O cérebro faz as contas em cenários, como o Jarvis rodando simulações para o Tony, e o resultado
// aparece num gráfico de linha no estilo HUD, embaixo da resposta.
public class Simulacao {
  private static final Pattern PEDIDO = Pattern.compile("^(?:(?:ultron|jarvis)[,\\s]+)?(?:"
      + "simula|simule|faz uma simulacao|faca uma simulacao|roda uma simulacao|"
      + "e se eu|se eu (?:guardar|juntar|economizar|investir|gastar|cortar|parar de|deixar de|vender|trabalhar|correr|treinar|estudar)|"
      + "em quanto tempo (?:eu )?(?:junto|consigo|compro|pago|chego)|quando (?:eu )?(?:consigo|vou conseguir) (?:comprar|juntar|pagar)|"
      + "quanto (?:eu )?(?:junto|economizo|teria|vou ter) (?:se|em|ate|depois))\\b");
  /** Comando que o cérebro manda para desenhar: "grafico | título | rótulo:valor; rótulo:valor". */
  private static final Pattern GRAFICO = Pattern.compile("^grafico\\s*\\|\\s*([^|]{1,60})\\|\\s*(.+)$", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

  /** Chamado pelo Cerebro.protocolo: transforma o pedido numa simulação com gráfico. */
  static String pedido(Context c, String fala) {
    String t = Abridor.normalizar(fala.trim());
    if (!PEDIDO.matcher(t).find()) return null;
    return "[Simulação] O chefe pediu uma simulação: \"" + fala.trim() + "\". Faça as contas de verdade, passo a passo, "
        + "com os números que ele deu (se faltar um número importante, como um preço atual, use pesquisar_internet; "
        + "se ainda faltar, assuma um valor razoável e diga qual). Compare 2 ou 3 cenários quando fizer sentido "
        + "(ex.: do jeito que ele disse, um mais agressivo e um mais lento). Depois chame executar_comandos com UM comando "
        + "exatamente assim: grafico | <título curto> | <rótulo>:<valor>; <rótulo>:<valor>; ... com de 4 a 12 pontos "
        + "da evolução do cenário principal ao longo do tempo (rótulos curtos como 'S1', 'Mar', 'Mês 6'; valores só "
        + "números, ponto como decimal, sem separador de milhar e sem R$). Por fim, responda em até 4 frases curtas, "
        + "no estilo Jarvis: o resultado principal primeiro (ex.: 'Em 38 semanas, chefe'), depois a comparação dos "
        + "cenários e uma sugestão esperta.";
  }

  /** Executa o comando "grafico | ..." vindo do cérebro. */
  static String comando(Context c, String fala) {
    Matcher m = GRAFICO.matcher(fala.trim());
    if (!m.find()) return null;
    Grafico.Dados d = Grafico.deTexto(m.group(1).trim(), m.group(2));
    if (d.valores.length < 2) return "Gráfico ignorado: preciso de pelo menos 2 pontos no formato rótulo:valor.";
    Grafico.pendente = d;
    return "Gráfico pronto na tela com " + d.valores.length + " pontos.";
  }
}
