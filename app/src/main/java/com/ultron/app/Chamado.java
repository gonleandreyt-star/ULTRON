package com.ultron.app;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.PowerManager;
import android.provider.Settings;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

// QUANDO O CHEFE CHAMA E O ULTRON NÃO ATENDE.
// 1) O modo escuta ouviu "Ultron" mas o Android não deixou abrir a tela (falta "Exibir sobre outros apps"):
//    em vez de ficar mudo, ele mostra uma notificação "Me chamou? Toque aqui".
// 2) "Por que você não me atendeu?": diagnóstico do que pode estar travando o chamado.
public class Chamado {
  private static final Pattern DIAGNOSTICO = Pattern.compile("\\b(por que|porque|pq) (?:voce )?(?:nao|não) (?:me )?(?:atendeu|respondeu|ouviu|escutou)\\b|"
      + "\\b(?:voce|vc) (?:nao|não) (?:me )?(?:atende|ouve|escuta) quando (?:eu )?(?:te )?chamo\\b|\\bdiagnostico do (?:chamado|modo escuta)\\b");

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("jarvis", Context.MODE_PRIVATE);
  }

  /** Chamado pelo modo escuta logo depois de ouvir o nome. */
  static void ouviuONome(Context c) {
    prefs(c).edit().putLong("escuta_acordou", System.currentTimeMillis()).apply();
    if (!Settings.canDrawOverlays(c)) { // o Android bloqueia abrir a tela em segundo plano
      Proativo.notificar(c, 4242, "ULTRON: me chamou?", "Toque aqui para falar comigo.",
          new Intent(c, MainActivity.class).setAction(Escuta.ACORDAR));
    }
  }

  static String comando(Context c, String fala) {
    String t = Abridor.normalizar(fala.trim());
    if (!DIAGNOSTICO.matcher(t).find()) return null;
    List<String> achados = new ArrayList<>();
    if (!Escuta.ligada(c)) {
      return "O modo escuta está desligado, chefe. Diga: liga o modo escuta. Sem ele eu só ouço com o app aberto.";
    }
    if (!Settings.canDrawOverlays(c)) {
      achados.add("falta a permissão Exibir sobre outros apps, então eu ouço mas não consigo abrir a tela sozinho");
    }
    PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
    if (pm != null && !pm.isIgnoringBatteryOptimizations(c.getPackageName())) {
      achados.add("a economia de bateria pode me desligar quando a tela apaga; deixe o ULTRON como Sem restrições");
    }
    if (VozDono.ligada(c)) {
      String dbg = prefs(c).getString("voz_debug", "");
      achados.add("a trava da sua voz está ligada" + (dbg.isEmpty() ? "" : " e da última vez: " + dbg)
          + "; se eu recuso sua voz, diga: aprende minha voz, de novo, num lugar silencioso");
    }
    String ouviu = prefs(c).getString("escuta_ouviu", "");
    long quando = prefs(c).getLong("escuta_acordou", 0);
    String r = achados.isEmpty() ? "Não achei nada travando, chefe. " : "Achei " + achados.size() + " motivo"
        + (achados.size() > 1 ? "s" : "") + ": " + String.join("; ", achados) + ". ";
    if (!ouviu.isEmpty()) r += "A última coisa que entendi no modo escuta foi: " + ouviu + ". ";
    if (quando > 0) {
      long min = (System.currentTimeMillis() - quando) / 60000;
      r += "A última vez que acordei com o seu chamado foi há " + (min < 1 ? "menos de um minuto" : min + " minutos") + ". ";
    }
    r += "Dica: fale Ultron sozinho, claro, e espere meio segundo antes do pedido.";
    return r;
  }
}
