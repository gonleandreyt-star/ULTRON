package com.ultron.app;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import java.util.regex.Pattern;

// DELIVERY: acompanha pedidos de comida e mercado (iFood, 99Food, Rappi, Uber Eats, Zé Delivery, Keeta, aiqfome...)
// pelas notificações dos próprios apps. Fala só o que importa: confirmado, saiu para entrega, entregador chegando,
// entregue, cancelado. Se o pedido ficar parado muito tempo depois de sair, avisa do atraso.
// "Cadê meu pedido?", "status do delivery", "liga/desliga o aviso de delivery".
public class Delivery {
  private static final Pattern APP = Pattern.compile("ifood|rappi|\\b99\\b|99 ?food|uber ?eats|ze delivery|ze\\b|keeta|aiqfome|delivery much|james|daki|"
      + "food|delivery|lanche|pizza|burger");
  // etapas, da mais importante para a menos (a primeira que bater vale)
  private static final String[][] ETAPAS = {
      {"cancelado", "cancelad|nao (?:foi|pode ser) entregue|estornad"},
      {"entregue", "foi entregue|pedido entregue|entrega (?:foi )?concluida|pedido concluido|bom apetite|avali[ae] (?:seu|o) pedido"},
      {"chegando", "chegando|esta (?:proximo|perto)|perto de voce|na porta|chegou ao (?:seu )?endereco|entregador chegou|aguardando voce|esta (?:no|em frente)"},
      {"saiu", "saiu para (?:a )?entrega|a caminho|esta indo|em rota|pedido coletado|entregador (?:ja )?(?:pegou|retirou|coletou)|retirou seu pedido|seguindo para"},
      {"atrasado", "atras(?:o|ad)|vai demorar|demorar um pouco mais|novo horario"},
      {"preparando", "em preparo|preparando|sendo preparad|na cozinha|separando seu pedido"},
      {"confirmado", "pedido (?:foi )?confirmado|confirmou (?:o |seu )?pedido|aceitou (?:o |seu )?pedido|pedido (?:foi )?aceito|recebemos seu pedido"},
  };
  private static final Pattern STATUS = Pattern.compile("\\b(?:cade|onde (?:esta|ta)|como (?:esta|ta)|status d[oa]) (?:o |a |meu |minha )?(?:pedido|delivery|comida|lanche|entrega do (?:ifood|pedido))\\b");
  private static final Pattern LIGAR = Pattern.compile("^(?:(?:ultron|jarvis)[,\\s]+)?(liga|ativa|desliga|desativa)(?:r)? (?:o )?avisos? (?:de|do) delivery[.!]*$");
  private static final long ATRASO = 50 * 60000L; // saiu e não chegou em 50 min: avisa

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("jarvis", Context.MODE_PRIVATE);
  }

  // ---------- notificações (chamado pelo AvisoService) ----------
  static void notar(Context c, String pacote, String quem, String texto) {
    try {
      if (!prefs(c).getBoolean("delivery", true)) return;
      String app = Bloqueio.nome(c, pacote);
      String nomeApp = Abridor.normalizar(app + " " + pacote);
      if (!APP.matcher(nomeApp).find()) return;
      String t = Abridor.normalizar(quem + " " + texto);
      if (t.matches(".*\\b(?:motorista|corrida|viagem|passageiro)\\b.*")) return; // 99 e Uber de corrida não são delivery
      String etapa = null;
      for (String[] e : ETAPAS) {
        if (Pattern.compile(e[1]).matcher(t).find()) {
          etapa = e[0];
          break;
        }
      }
      if (etapa == null) return;
      SharedPreferences p = prefs(c);
      String antes = p.getString("delivery_etapa", "");
      long quando = p.getLong("delivery_quando", 0);
      long agora = System.currentTimeMillis();
      // mesma etapa repetida (os apps reenviam a notificação): ignora
      if (etapa.equals(antes) && app.equals(p.getString("delivery_app", "")) && agora - quando < 3 * 3600000L) return;
      p.edit().putString("delivery_etapa", etapa).putString("delivery_app", app).putLong("delivery_quando", agora)
          .putString("delivery_texto", texto.length() > 140 ? texto.substring(0, 140) : texto).apply();
      String frase;
      boolean falar = true;
      switch (etapa) {
        case "confirmado":
          frase = "Pedido confirmado no " + app + ".";
          falar = false;
          break;
        case "preparando":
          frase = "Seu pedido do " + app + " está sendo preparado.";
          falar = false;
          break;
        case "saiu":
          frase = "Seu pedido do " + app + " saiu para entrega.";
          agendarAtraso(c, agora + ATRASO);
          break;
        case "chegando":
          frase = "O entregador do " + app + " está chegando. Hora de descer.";
          cancelarAtraso(c);
          break;
        case "entregue":
          frase = "Pedido do " + app + " entregue. Bom apetite.";
          cancelarAtraso(c);
          break;
        case "cancelado":
          frase = "Atenção: o pedido do " + app + " foi cancelado. Confira se o estorno vai cair.";
          cancelarAtraso(c);
          break;
        default: // atrasado
          frase = "O " + app + " avisou que o pedido vai atrasar.";
          break;
      }
      Proativo.notificar(c, 6600, "Delivery · " + app, frase, new Intent(c, MainActivity.class));
      if (falar && !Fantasma.ativo(c)) Proativo.dizer(c, frase, () -> { });
    } catch (Exception ignorado) {
      // nunca derruba as notificações
    }
  }

  // ---------- comandos ----------
  static String comando(Context c, String fala) {
    String t = Abridor.normalizar(fala.trim());
    java.util.regex.Matcher m = LIGAR.matcher(t);
    if (m.find()) {
      boolean ligar = m.group(1).matches("liga|ativa");
      prefs(c).edit().putBoolean("delivery", ligar).apply();
      return ligar ? "Aviso de delivery ligado. Quando pedir comida, eu acompanho." : "Aviso de delivery desligado.";
    }
    if (!STATUS.matcher(t).find()) return null;
    SharedPreferences p = prefs(c);
    String etapa = p.getString("delivery_etapa", "");
    long quando = p.getLong("delivery_quando", 0);
    long min = (System.currentTimeMillis() - quando) / 60000;
    if (etapa.isEmpty() || min > 6 * 60) return "Não vi nenhum pedido de delivery nas últimas horas.";
    String app = p.getString("delivery_app", "app");
    String ha = min < 1 ? "agora há pouco" : "há " + min + " min";
    switch (etapa) {
      case "saiu":
        return "Saiu para entrega " + ha + " pelo " + app + "." + (min > 40 ? " Já está demorando; se passar de 50 minutos, eu aviso." : " Deve chegar logo.");
      case "chegando":
        return "O entregador do " + app + " avisou que estava chegando " + ha + ".";
      case "entregue":
        return "O pedido do " + app + " foi entregue " + ha + ".";
      case "cancelado":
        return "O pedido do " + app + " foi cancelado " + ha + ".";
      case "preparando":
        return "Está sendo preparado desde " + ha + " no " + app + ".";
      case "atrasado":
        return "O " + app + " avisou de atraso " + ha + ". Última mensagem: " + p.getString("delivery_texto", "");
      default:
        return "Pedido confirmado no " + app + " " + ha + ". Ainda não saiu para entrega.";
    }
  }

  // ---------- atraso ----------
  private static PendingIntent alarme(Context c) {
    return PendingIntent.getBroadcast(c, 6601, new Intent(c, Atraso.class).setAction("com.ultron.app.DELIVERY_ATRASO"),
        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
  }

  private static void agendarAtraso(Context c, long quando) {
    AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
    if (am != null) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, quando, alarme(c));
  }

  private static void cancelarAtraso(Context c) {
    AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
    if (am != null) am.cancel(alarme(c));
  }

  public static class Atraso extends BroadcastReceiver {
    @Override
    public void onReceive(Context contexto, Intent i) {
      Context c = contexto.getApplicationContext();
      if (!"saiu".equals(prefs(c).getString("delivery_etapa", ""))) return;
      String app = prefs(c).getString("delivery_app", "delivery");
      String frase = "O pedido do " + app + " saiu há quase uma hora e ainda não chegou. Vale chamar o suporte no app.";
      Proativo.notificar(c, 6600, "Delivery atrasado", frase, new Intent(c, MainActivity.class));
      Proativo.dizer(c, frase, () -> { });
    }
  }
}
