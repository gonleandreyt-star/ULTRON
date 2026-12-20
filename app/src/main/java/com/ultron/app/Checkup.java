package com.ultron.app;

import android.Manifest;
import android.app.AlarmManager;
import android.app.AppOpsManager;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.PowerManager;
import android.os.Process;
import android.provider.Settings;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

// CHECKUP GERAL: confere tudo que costuma quebrar o ULTRON sem ninguém perceber (permissão que caiu depois de
// atualizar, leitor de notificações desligado, economia de bateria, alarmes perdidos) e conserta o que dá sozinho.
// Roda sozinho uma vez por dia quando você abre o app (só avisa se achar algo importante) e por voz:
// "faz um checkup", "diagnóstico geral", "está tudo funcionando?", "o que está faltando?".
// "Conserta" / "abre o que falta": abre a primeira tela de configuração que está faltando.
public class Checkup {
  private static final Pattern PEDIDO = Pattern.compile("\\b(?:faz(?: um)?|faca(?: um)?|roda(?: um)?) (?:checkup|check up|diagnostico)\\b|"
      + "\\bdiagnostico geral\\b|\\b(?:ta|esta) tudo funcionando\\b|\\bo que (?:esta|ta) faltando\\b|^(?:ultron[,\\s]+)?checkup[?.!]*$");
  private static final Pattern CONSERTAR = Pattern.compile("^(?:(?:ultron|jarvis)[,\\s]+)?(?:conserta|arruma|abre o que falta|"
      + "ajeita|resolve) (?:isso|tudo|o que falta|as permissoes|o checkup)?[.!]*$");

  private static class Problema {
    final String texto;
    final boolean grave;
    final String tela; // ação de Configurações para resolver (ou null)

    Problema(String texto, boolean grave, String tela) {
      this.texto = texto;
      this.grave = grave;
      this.tela = tela;
    }
  }

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("jarvis", Context.MODE_PRIVATE);
  }

  static String comando(Context c, String fala) {
    String t = Abridor.normalizar(fala.trim());
    if (PEDIDO.matcher(t).find()) return relatorio(c, true);
    if (CONSERTAR.matcher(t).find() && prefs(c).getLong("checkup_quando", 0) > System.currentTimeMillis() - 600000) {
      List<Problema> ps = verificar(c);
      for (Problema p : ps) {
        if (p.tela == null) continue;
        abrir(c, p.tela);
        return "Abri a tela para resolver: " + p.texto + ". Volte aqui e diga: faz um checkup.";
      }
      return ps.isEmpty() ? "Não tem nada para consertar, chefe." : "O que falta eu não consigo abrir sozinho: " + ps.get(0).texto + ".";
    }
    return null;
  }

  /** Uma vez por dia, ao abrir o app: conserta o que dá e só fala se tiver algo grave. */
  static String automatico(Context c) {
    long agora = System.currentTimeMillis();
    if (agora - prefs(c).getLong("checkup_auto", 0) < 20 * 3600000L) return null;
    prefs(c).edit().putLong("checkup_auto", agora).apply();
    List<Problema> ps = verificar(c);
    for (Problema p : ps) if (p.grave) return relatorio(c, false);
    return null;
  }

  static String relatorio(Context c, boolean completo) {
    consertarSozinho(c);
    List<Problema> ps = verificar(c);
    prefs(c).edit().putLong("checkup_quando", System.currentTimeMillis()).apply();
    if (ps.isEmpty()) return "Checkup completo: todos os sistemas funcionando, chefe. Permissões, alarmes e leitor de mensagens em ordem.";
    StringBuilder r = new StringBuilder(completo ? "Checkup feito. " : "Chefe, achei problema nos meus sistemas. ");
    int graves = 0;
    for (Problema p : ps) if (p.grave) graves++;
    r.append(graves > 0 ? graves + " importante" + (graves > 1 ? "s" : "") + ": " : "Detalhes: ");
    List<String> l = new ArrayList<>();
    for (Problema p : ps) if (p.grave || completo) l.add(p.texto);
    r.append(String.join("; ", l)).append(". Diga: conserta, que eu abro a tela certa.");
    return r.toString();
  }

  /** O que dá para arrumar sem o chefe: religar leitor de notificações e remarcar todos os alarmes. */
  private static void consertarSozinho(Context c) {
    Notificacoes.religar(c);
    try {
      Mente.agendar(c);
      Agenda.reagendar(c);
      Missao.agendarCobranca(c);
      Despertar.agendar(c);
      Pergunta.agendar(c);
      Ambiente.agendar(c);
      Rotina.agendar(c);
      Rastreio.agendar(c);
      Rede.agendar(c);
      Operacao.agendar(c);
    } catch (Exception ignorado) {
      // um alarme que falhe não impede o resto
    }
  }

  private static List<Problema> verificar(Context c) {
    List<Problema> ps = new ArrayList<>();
    String pacote = c.getPackageName();
    if (prefs(c).getString("chave", "").isEmpty()) ps.add(new Problema("falta a chave do Gemini (meu cérebro)", true, null));
    if (!Controle.ligado()) ps.add(new Problema("o controle de apps (Acessibilidade) está desligado: sem ele não mexo na tela, "
        + "não bloqueio apps e não sei se você está no WhatsApp", true, Settings.ACTION_ACCESSIBILITY_SETTINGS));
    String ouvintes = Settings.Secure.getString(c.getContentResolver(), "enabled_notification_listeners");
    boolean leitor = ouvintes != null && ouvintes.contains(pacote);
    if (!leitor) ps.add(new Problema("o acesso às notificações está desligado: sem ele não leio nem respondo mensagens", true,
        "android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"));
    else if (AvisoService.ativo == null) ps.add(new Problema("o leitor de notificações está permitido mas caiu; já pedi para religar. "
        + "Se as respostas não voltarem, desligue e ligue o ULTRON em Acesso às notificações", true,
        "android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"));
    if (c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
      ps.add(new Problema("sem permissão do microfone", true, Settings.ACTION_APPLICATION_DETAILS_SETTINGS));
    if (Build.VERSION.SDK_INT >= 33 && c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
      ps.add(new Problema("minhas notificações estão bloqueadas: avisos e alarmes não aparecem", true, Settings.ACTION_APPLICATION_DETAILS_SETTINGS));
    PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
    if (pm != null && !pm.isIgnoringBatteryOptimizations(pacote))
      ps.add(new Problema("a economia de bateria pode me desligar com a tela apagada (deixe como Sem restrições)", true,
          Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
    if (Build.VERSION.SDK_INT >= 31) {
      AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
      if (am != null && !am.canScheduleExactAlarms())
        ps.add(new Problema("alarmes exatos desligados: despertador e lembretes podem atrasar", true, "android.settings.REQUEST_SCHEDULE_EXACT_ALARM"));
    }
    if (!Settings.canDrawOverlays(c))
      ps.add(new Problema("falta Exibir sobre outros apps: quando você me chama, não consigo abrir a tela sozinho", false,
          Settings.ACTION_MANAGE_OVERLAY_PERMISSION));
    if (c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
        && c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED)
      ps.add(new Problema("sem localização: clima, alertas de chuva e Wi-Fi de casa não funcionam", false, Settings.ACTION_APPLICATION_DETAILS_SETTINGS));
    NotificationManager nm = c.getSystemService(NotificationManager.class);
    if (nm != null && !nm.isNotificationPolicyAccessGranted())
      ps.add(new Problema("sem acesso ao Não perturbe: o modo sono e o modo fantasma não silenciam o celular", false,
          Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS));
    AppOpsManager ops = (AppOpsManager) c.getSystemService(Context.APP_OPS_SERVICE);
    if (ops != null) {
      @SuppressWarnings("deprecation")
      int modo = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), pacote);
      if (modo != AppOpsManager.MODE_ALLOWED)
        ps.add(new Problema("sem Acesso ao uso: o tempo de tela não funciona", false, Settings.ACTION_USAGE_ACCESS_SETTINGS));
    }
    // graves primeiro
    List<Problema> ordem = new ArrayList<>();
    for (Problema p : ps) if (p.grave) ordem.add(p);
    for (Problema p : ps) if (!p.grave) ordem.add(p);
    return ordem;
  }

  private static void abrir(Context c, String acao) {
    try {
      Intent i = new Intent(acao).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
      if (acao.equals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS) || acao.equals(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
          || acao.equals("android.settings.REQUEST_SCHEDULE_EXACT_ALARM"))
        i.setData(android.net.Uri.parse("package:" + c.getPackageName()));
      c.startActivity(i);
    } catch (Exception e) {
      c.startActivity(new Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }
  }
}
