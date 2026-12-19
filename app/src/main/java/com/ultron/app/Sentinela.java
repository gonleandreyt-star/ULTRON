package com.ultron.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// SENTINELA ANTIGOLPE: cada mensagem que chega (WhatsApp, SMS, Telegram, e-mail, qualquer app) passa por uma triagem
// local e grátis. Se tiver cara de golpe (Pix urgente, "troquei de número", código de verificação, link encurtado,
// conta bloqueada, prêmio, taxa dos Correios...), o Gemini confirma e o ULTRON avisa na hora, em voz e notificação.
// Comandos: "liga/desliga o antigolpe", "teve algum golpe hoje?".
public class Sentinela {
  private static final String CANAL = "ultron_golpe";
  private static final int NOTIF = 6100;
  private static final int MAX_GEMINI_DIA = 30;
  private static final String U = "^(?:(?:ultron|jarvis)[,\\s]+)?(?:por favor[,\\s]+)?";

  // ---------- a triagem local: cada sinal soma pontos ----------
  private static final Pattern LINK = Pattern.compile("(https?://|www\\.|\\b[a-z0-9-]+\\.(com|net|org|info|xyz|top|site|online|"
      + "click|link|shop|app|io|me|ly|cc|br)\\b)");
  private static final Pattern LINK_CURTO = Pattern.compile("\\b(bit\\.ly|tinyurl|cutt\\.ly|encurtador|t\\.co/|is\\.gd|"
      + "rebrand\\.ly|shorturl|s\\.id|abre\\.ai|l\\.ead\\.me|bit\\.do|ow\\.ly)|https?://\\d+\\.\\d+\\.\\d+\\.\\d+");
  // marca famosa dentro de um site que não é o oficial (nubank-seguro.com, correios-taxa.online...)
  private static final Pattern MARCA_FALSA = Pattern.compile("\\b[a-z0-9.-]*(nubank|itau|bradesco|caixa|santander|correios|"
      + "receita|gov|serasa|detran|mercadolivre|mercadopago|picpay|inter|netflix|shopee|amazon|whatsapp|banco)[a-z0-9-]*"
      + "[-.](?!com\\.br\\b|gov\\.br\\b)[a-z0-9.-]*\\.(com|net|org|info|xyz|top|site|online|click|link|shop|app|io|cc|me|live)\\b");
  private static final Pattern NUMERO_NOVO = Pattern.compile("\\b(troquei de (numero|celular|chip)|(esse|este|anota) (e |eh )?"
      + "(o )?meu (novo )?numero|meu numero novo|numero novo|(meu )?celular (quebrou|caiu|foi roubado)|perdi (meu|o) celular|"
      + "salva (esse|este) numero)\\b");
  private static final Pattern PIX_PEDIDO = Pattern.compile("\\b(pix|transferencia|transfere|deposita|deposito|me empresta|"
      + "empresta|boleto)\\b.*\\b(urgente|agora|hoje|rapido|preciso|devolvo|amanha te pago|consegue|pode fazer|faz pra mim)\\b"
      + "|\\b(preciso|consegue|pode)\\b.*\\b(pix|transferencia|boleto)\\b");
  private static final Pattern CODIGO = Pattern.compile("\\b(me (passa|manda|envia|fala) o codigo|(o |um )?codigo (que )?"
      + "(chegou|te enviei|enviei|foi enviado)|codigo de (6|seis) digitos|confirma o codigo|codigo de verificacao do whatsapp"
      + "|engano.*codigo|codigo.*engano)\\b");
  private static final Pattern ISCA = Pattern.compile("\\b(conta (foi )?(bloqueada|suspensa|desativada)|cpf (irregular|bloqueado|"
      + "cancelado|pendente)|regularize|regularizar|pendencia|irregularidade|encomenda (retida|taxada|aguardando)|"
      + "taxa (de )?(entrega|liberacao|alfandega)|receita federal|restituicao|premio|premiad[oa]|sorteado|voce ganhou|"
      + "resgate|resgatar|pontos (expiram|vencem|irao expirar)|cartao (clonado|bloqueado)|compra (nao reconhecida|suspeita)|"
      + "central de seguranca|atualize seus dados|atualizacao cadastral|valide (sua|seus)|confirme (seus|sua) dados|"
      + "multa (pendente|em aberto)|nome (sera )?negativado|divida|acordo|limpa nome|emprego|vaga|renda extra|"
      + "ganhe (ate )?r\\$|investimento|lucro garantido|dobra(r)? seu dinheiro)\\b");
  private static final Pattern URGENCIA = Pattern.compile("\\b(urgente|imediatamente|ultimo aviso|ultima chance|hoje ainda|"
      + "em (ate )?24 ?h|em (ate )?(2|duas|24) horas|sera (bloquead|cancelad|suspens)\\w*|evite|nao ignore)\\b");
  private static final Pattern PACOTE_BANCO = Pattern.compile("(bank|banco|itau|bradesco|caixa|santander|nubank|inter\\.|"
      + "picpay|mercadopago|pagseguro|pagbank|c6|neon|sicoob|sicredi|bb\\.)");

  private static final Pattern LIGAR = Pattern.compile(U + "(liga|ligue|ativa|ative|desliga|desligue|desativa|desative) "
      + "(o |a )?(antigolpe|anti golpe|sentinela|protecao contra golpes?|alerta de golpes?)[.!]*$");
  private static final Pattern RELATORIO = Pattern.compile("\\b(teve|tem|chegou|apareceu) (algum |alguma )?(golpe|tentativa de golpe|"
      + "mensagem suspeita)|\\b(alertas|historico) de golpes?\\b|\\bgolpes? (de )?hoje\\b");

  private static final LinkedHashSet<Integer> vistos = new LinkedHashSet<>();

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("jarvis", Context.MODE_PRIVATE);
  }

  static boolean ligada(Context c) {
    return prefs(c).getBoolean("sentinela", true);
  }

  /** Chamado pelo AvisoService a cada notificação. Rápido: o que é pesado vai para outra thread. */
  static void analisar(Context c, String pacote, String quem, String texto) {
    try {
      if (!ligada(c) || pacote == null || pacote.equals(c.getPackageName()) || pacote.equals("android")
          || pacote.startsWith("com.android.systemui")) return;
      if (PACOTE_BANCO.matcher(pacote.toLowerCase(Locale.ROOT)).find()) return; // aviso do app do banco é legítimo
      String t = Abridor.normalizar(quem + " " + texto);
      int h = (pacote + "|" + quem + "|" + texto).hashCode();
      synchronized (vistos) {
        if (!vistos.add(h)) return;
        if (vistos.size() > 200) vistos.remove(vistos.iterator().next());
      }
      List<String> sinais = new ArrayList<>();
      int pontos = pontuar(t, sinais);
      if (pontos < 4) return;
      final Context app = c.getApplicationContext();
      final int p = pontos;
      new Thread(() -> confirmar(app, pacote, quem, texto, p, sinais)).start();
    } catch (Exception ignorado) {
      // a sentinela nunca pode derrubar as notificações
    }
  }

  static int pontuar(String t, List<String> sinais) {
    int p = 0;
    boolean link = LINK.matcher(t).find();
    if (LINK_CURTO.matcher(t).find()) {
      p += 3;
      sinais.add("link encurtado ou estranho");
    }
    if (MARCA_FALSA.matcher(t).find()) {
      p += 4;
      sinais.add("site que imita uma empresa conhecida");
    }
    if (NUMERO_NOVO.matcher(t).find()) {
      p += 3;
      sinais.add("diz que trocou de número");
    }
    if (PIX_PEDIDO.matcher(t).find()) {
      p += 3;
      sinais.add("pede dinheiro ou Pix com pressa");
    }
    if (CODIGO.matcher(t).find()) {
      p += 5;
      sinais.add("pede código de verificação");
    }
    if (ISCA.matcher(t).find()) {
      p += link ? 3 : 2;
      sinais.add("isca comum de golpe");
    }
    if (URGENCIA.matcher(t).find()) {
      p += 1;
      sinais.add("pressão para agir rápido");
    }
    if (link && p > 0) p += 1;
    return p;
  }

  private static void confirmar(Context c, String pacote, String quem, String texto, int pontos, List<String> sinais) {
    String tipo = "golpe";
    String motivo = String.join(", ", sinais);
    boolean golpe;
    String chave = prefs(c).getString("chave", "");
    String hoje = new SimpleDateFormat("yyyyMMdd", Locale.ROOT).format(new Date());
    int usados = hoje.equals(prefs(c).getString("sentinela_dia", "")) ? prefs(c).getInt("sentinela_usos", 0) : 0;
    if (!chave.isEmpty() && usados < MAX_GEMINI_DIA) {
      prefs(c).edit().putString("sentinela_dia", hoje).putInt("sentinela_usos", usados + 1).apply();
      try {
        String sistema = "Você é um especialista brasileiro em golpes digitais (Pix, WhatsApp clonado, falso parente, "
            + "phishing, falsa central do banco, falsa entrega, falso emprego, falso investimento). Analise a mensagem e "
            + "responda só um JSON: {\"golpe\": true/false, \"confianca\": 0-100, \"tipo\": \"nome curto do golpe\", "
            + "\"motivo\": \"uma frase curta e simples explicando o sinal mais forte\"}. Seja rigoroso: mensagem normal de "
            + "amigo, propaganda comum de loja ou aviso real não é golpe.";
        String pedido = "App: " + pacote + "\nRemetente: " + quem + "\nMensagem: " + texto
            + "\nSinais que a triagem viu: " + motivo;
        JSONObject r = new JSONObject(Agente.gerar(chave, sistema, pedido, true, 400));
        golpe = r.optBoolean("golpe") && r.optInt("confianca", 0) >= 60;
        if (!r.optString("tipo").isEmpty()) tipo = r.optString("tipo");
        if (!r.optString("motivo").isEmpty()) motivo = r.optString("motivo");
      } catch (Exception e) {
        golpe = pontos >= 6; // sem o Gemini: só os casos bem claros
      }
    } else {
      golpe = pontos >= 6;
    }
    if (!golpe) return;
    alertar(c, quem, tipo, motivo);
  }

  private static void alertar(Context c, String quem, String tipo, String motivo) {
    String fala = "Chefe, cuidado: a mensagem de " + quem + " tem cara de " + tipo + ". " + motivo
        + (motivo.endsWith(".") ? "" : ".") + " Não clique em links, não passe códigos e não faça Pix.";
    String hora = new SimpleDateFormat("dd/MM HH:mm", Locale.ROOT).format(new Date());
    List<String> lista = new ArrayList<>();
    String antes = prefs(c).getString("golpes", "");
    if (!antes.isEmpty()) lista.addAll(Arrays.asList(antes.split("\n")));
    lista.add(hora + " " + quem + ": " + tipo);
    while (lista.size() > 15) lista.remove(0);
    prefs(c).edit().putString("golpes", String.join("\n", lista)).apply();
    try {
      NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
      if (nm != null) {
        nm.createNotificationChannel(new NotificationChannel(CANAL, "ULTRON antigolpe", NotificationManager.IMPORTANCE_HIGH));
        PendingIntent abrir = PendingIntent.getActivity(c, NOTIF, new Intent(c, MainActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        nm.notify(NOTIF + Math.abs(quem.hashCode() % 50), new Notification.Builder(c, CANAL)
            .setContentTitle("⚠ Possível golpe: " + quem)
            .setContentText(tipo + ". " + motivo)
            .setStyle(new Notification.BigTextStyle().bigText(fala))
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentIntent(abrir)
            .setAutoCancel(true)
            .build());
      }
    } catch (Exception ignorado) {
      // sem notificação
    }
    Proativo.dizer(c, fala, () -> { });
  }

  // ---------- comandos ----------
  static String comando(Context c, String fala) {
    String t = Abridor.normalizar(fala.trim());
    Matcher m = LIGAR.matcher(t);
    if (m.find()) {
      boolean ligar = !m.group(1).startsWith("des");
      prefs(c).edit().putBoolean("sentinela", ligar).apply();
      return ligar ? "Antigolpe ligado. Toda mensagem que chegar passa por mim primeiro, chefe."
          : "Antigolpe desligado. Boa sorte com os golpistas, chefe.";
    }
    if (RELATORIO.matcher(t).find()) {
      String g = prefs(c).getString("golpes", "");
      if (g.isEmpty()) return "Nenhuma tentativa de golpe até agora, chefe. Os golpistas estão com medo de mim.";
      String[] ls = g.split("\n");
      List<String> ult = new ArrayList<>();
      for (int i = Math.max(0, ls.length - 5); i < ls.length; i++) ult.add(ls[i]);
      return "Tentativas de golpe que eu peguei: " + String.join("; ", ult) + ".";
    }
    return null;
  }
}
