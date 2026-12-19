package com.ultron.app;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.ContactsContract;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// MODO RÁPIDO: mensagens em 2 ou 3 segundos, sem o Gemini ficar lendo a tela passo a passo.
// "manda no WhatsApp pra Maria dizendo que eu chego às 8", "diz pro João que eu já saí", "manda SMS pra mãe: tô chegando".
// 1) Se a pessoa mandou mensagem há pouco, responde direto pela notificação (instantâneo).
// 2) Senão, acha o número nos contatos, abre a conversa já com o texto escrito e toca em Enviar.
public class Rapido {
  private static final String U = "^(?:(?:ultron|jarvis)[,\\s]+)?(?:por favor[,\\s]+)?";
  private static final String APP = "(?:\\s+(?:no|pelo|por|via)\\s+(whatsapp|whats|zap|zapzap|sms|torpedo))?";
  private static final Pattern MANDAR = Pattern.compile(U
      + "(?:manda|mande|envia|envie|escreve|escreva|fala|fale|diz|diga|avisa|avise)"
      + "(?:\\s+(?:uma|um))?(?:\\s+(mensagem|msg|zap|whats|recado|sms|torpedo))?" + APP
      + "\\s+(?:para|pra|pro|pros|pras|a|ao)\\s+(?:o |a )?(.+?)" + APP
      + "(?:\\s*(?:dizendo|falando|escrevendo|avisando)(?:\\s+que)?\\s+|\\s*[:,]\\s*|\\s+que\\s+)(.+)$");
  private static final String WHATS = "com.whatsapp";
  private static final String WHATS_BUSINESS = "com.whatsapp.w4b";

  /** Devolve a resposta ou null se não for um pedido de mensagem que dê para fazer rápido. */
  static String comando(Context c, String fala) {
    String orig = fala.trim();
    Matcher m = MANDAR.matcher(Abridor.normalizar(orig));
    if (!m.find()) return null;
    String tipo = m.group(1);
    String app = m.group(2) != null ? m.group(2) : m.group(4);
    String nome = m.group(3).trim();
    // o texto sai da fala original, com acentos
    String texto = textoOriginal(orig, m.start(5));
    if (texto.isEmpty() || nome.isEmpty() || nome.split("\\s+").length > 4
        || nome.matches("(mim|me|voce|vc|ele|ela|eles|elas|todo mundo|todos)")) return null;
    boolean sms = (app != null && (app.equals("sms") || app.equals("torpedo")))
        || (tipo != null && (tipo.equals("sms") || tipo.equals("torpedo")));

    // 1) responder pela notificação: não abre nada
    if (!sms) {
      String r = AvisoService.responder(c, nome, texto);
      if (r != null && r.startsWith("Respondido")) return r.replace("Respondido para", "Enviado para").replace(".", ", chefe.");
    }

    // 2) número nos contatos
    if (c.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
      if (c instanceof Activity) ((Activity) c).requestPermissions(new String[]{Manifest.permission.READ_CONTACTS}, 9);
      return "Para mandar rápido eu preciso ver seus contatos, chefe. Autorize e peça de novo.";
    }
    String[] achado = contato(c, nome);
    if (achado == null && nome.matches("^(minha|meu|a minha|o meu) .+")) achado = contato(c, nome.replaceFirst("^(a |o )?(minha|meu) ", ""));
    if (achado == null) return null; // não achei: o Gemini procura dentro do app
    if (achado[0].startsWith("?")) return "Qual " + nome + ", chefe: " + achado[0].substring(1) + "?";
    String quem = achado[0];
    String numero = achado[1];

    Intent abrir;
    String[] ids;
    if (sms) {
      abrir = new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(numero))).putExtra("sms_body", texto);
      ids = new String[]{"com.google.android.apps.messaging:id/send_message_button_icon",
          "com.google.android.apps.messaging:id/send_message_button_container", "com.android.mms:id/send_button_sms"};
    } else {
      String pacote = instalado(c, WHATS_BUSINESS) && !instalado(c, WHATS) ? WHATS_BUSINESS : WHATS;
      abrir = new Intent(Intent.ACTION_VIEW, Uri.parse("https://api.whatsapp.com/send?phone=" + internacional(numero)
          + "&text=" + Uri.encode(texto))).setPackage(pacote);
      ids = new String[]{pacote + ":id/send", pacote + ":id/send_container"};
    }
    abrir.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    try {
      c.startActivity(abrir);
    } catch (Exception e) {
      try {
        if (sms) throw e;
        abrir.setPackage(WHATS.equals(abrir.getPackage()) ? WHATS_BUSINESS : WHATS);
        ids = new String[]{abrir.getPackage() + ":id/send", abrir.getPackage() + ":id/send_container"};
        c.startActivity(abrir);
      } catch (Exception e2) {
        return "Não consegui abrir a conversa com " + quem + ", chefe. O WhatsApp está instalado?";
      }
    }
    String onde = sms ? "por SMS" : "no WhatsApp";
    if (!Controle.ligado()) {
      return "Abri a conversa com " + quem + " " + onde + " com a mensagem escrita. É só tocar em enviar, chefe. "
          + "Ligue o controle de apps na Acessibilidade para eu enviar sozinho.";
    }
    final Context app2 = c.getApplicationContext();
    final String[] botoes = ids;
    new Thread(() -> {
      boolean foi = Controle.tocarQuandoAparecer(botoes, new String[]{"Enviar", "Send"}, 7000);
      if (!foi) {
        Proativo.dizer(app2, "Não achei o botão de enviar, chefe. A mensagem para " + quem + " ficou escrita, é só tocar.",
            () -> { });
      }
    }).start();
    return "Enviando para " + quem + " " + onde + ": " + texto;
  }

  /** Pega o texto da fala original a partir da posição achada na versão sem acento (mesmo tamanho). */
  private static String textoOriginal(String orig, int inicio) {
    String t = Abridor.normalizar(orig).length() == orig.length() && inicio <= orig.length()
        ? orig.substring(inicio) : Abridor.normalizar(orig).substring(inicio);
    t = t.trim().replaceAll("^[\"'“]+|[\"'”]+$", "").trim();
    if (t.isEmpty()) return t;
    return t.substring(0, 1).toUpperCase(Locale.ROOT) + t.substring(1);
  }

  /** {nome, número}, {"?Ana Paula ou Ana Clara", ""} se tiver dúvida, ou null se não achar. */
  private static String[] contato(Context c, String nome) {
    String alvo = Abridor.normalizar(nome).replace(" ", "");
    String melhorNome = null, melhorNumero = null;
    int nota = 0;
    Set<String> empatados = new LinkedHashSet<>();
    String[] col = {ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER};
    try (Cursor cur = c.getContentResolver().query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, col, null, null, null)) {
      while (cur != null && cur.moveToNext()) {
        String n = cur.getString(0);
        if (n == null) continue;
        String chave = Abridor.normalizar(n).replace(" ", "");
        int p = chave.equals(alvo) ? 3 : chave.startsWith(alvo) ? 2 : 0;
        if (p == 0) continue;
        if (p > nota) {
          nota = p;
          melhorNome = n;
          melhorNumero = cur.getString(1);
          empatados.clear();
          empatados.add(n);
        } else if (p == nota) {
          empatados.add(n);
        }
      }
    } catch (Exception e) {
      return null;
    }
    if (melhorNumero == null) return null;
    if (empatados.size() > 1) {
      if (nota == 3) return new String[]{melhorNome, melhorNumero}; // mesmo nome repetido: mesmo contato
      String[] l = empatados.toArray(new String[0]);
      return new String[]{"?" + l[0] + " ou " + l[1], ""};
    }
    return new String[]{melhorNome, melhorNumero};
  }

  /** "(11) 98888-7777" vira "5511988887777". */
  static String internacional(String numero) {
    boolean mais = numero.trim().startsWith("+");
    String d = numero.replaceAll("\\D", "");
    if (mais) return d;
    if (d.startsWith("00")) return d.substring(2);
    boolean zero = d.startsWith("0");
    if (zero) d = d.substring(1);
    if (!zero && d.startsWith("55") && (d.length() == 12 || d.length() == 13)) return d; // já tem o 55
    if (d.length() == 12 || d.length() == 13) d = d.substring(2); // 0 + operadora + DDD + número
    return d.length() <= 11 ? "55" + d : d;
  }

  private static boolean instalado(Context c, String pacote) {
    try {
      c.getPackageManager().getPackageInfo(pacote, 0);
      return true;
    } catch (Exception e) {
      return false;
    }
  }
}
