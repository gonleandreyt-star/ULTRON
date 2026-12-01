package com.ultron.app;

import android.app.ActivityOptions;
import android.app.Notification;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.service.notification.StatusBarNotification;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

// Notificações da barra: o ULTRON lista, abre, aperta os botões (Marcar como lida, Responder...), responde e limpa.
// Usa o acesso às notificações que o AvisoService já tem.
public class Notificacoes {
  private static final List<StatusBarNotification> lista = new ArrayList<>();
  private static final int MAX = 25;

  static String executar(Context c, String acao, int numero, String texto) {
    AvisoService s = AvisoService.ativo;
    if (s == null) {
      try {
        Intent i = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        c.startActivity(i);
      } catch (Exception ignorado) {
        // sem tela
      }
      return "O acesso às notificações do ULTRON está desligado. Abri a tela: o chefe liga 'ULTRON - avisos de mensagens'.";
    }
    String a = Controle.chave(acao);
    try {
      if (a.startsWith("ler") || a.startsWith("list")) return listar(c, s);
      if (a.contains("todas")) {
        s.cancelAllNotifications();
        return "Todas as notificações que podiam ser limpas foram limpas.";
      }
      StatusBarNotification sbn = pegar(numero);
      if (sbn == null) return "A notificação [" + numero + "] não existe. Use a ação ler primeiro.";
      Notification n = sbn.getNotification();
      if (a.startsWith("abr")) {
        if (n.contentIntent == null) return "Essa notificação não abre nada.";
        enviar(c, n.contentIntent, null);
        if ((n.flags & Notification.FLAG_AUTO_CANCEL) != 0) s.cancelNotification(sbn.getKey());
        return "Abri a notificação de " + app(c, sbn.getPackageName()) + ". Use ver_tela para ver o que apareceu.";
      }
      if (a.startsWith("respond")) {
        if (texto.trim().isEmpty()) return "Falta o texto da resposta.";
        for (Notification.Action ac : acoes(n)) {
          RemoteInput[] ris = ac.getRemoteInputs();
          if (ris == null || ris.length == 0) continue;
          Intent i = new Intent();
          Bundle b = new Bundle();
          for (RemoteInput ri : ris) b.putCharSequence(ri.getResultKey(), texto);
          RemoteInput.addResultsToIntent(ris, i, b);
          enviar(c, ac.actionIntent, i);
          return "Resposta enviada pela notificação de " + app(c, sbn.getPackageName()) + ".";
        }
        return "Essa notificação não tem resposta rápida. Abra a notificação e responda pela tela.";
      }
      if (a.startsWith("botao") || a.startsWith("apert")) {
        String alvo = Controle.chave(texto);
        for (Notification.Action ac : acoes(n)) {
          if (ac.title != null && Controle.chave(ac.title.toString()).contains(alvo) && ac.actionIntent != null) {
            enviar(c, ac.actionIntent, null);
            return "Apertei '" + ac.title + "'.";
          }
        }
        return "Essa notificação não tem o botão '" + texto + "'.";
      }
      if (a.startsWith("limp") || a.startsWith("apag") || a.startsWith("disp")) {
        if (!sbn.isClearable()) return "Essa notificação é fixa e não pode ser limpa.";
        s.cancelNotification(sbn.getKey());
        return "Notificação limpa.";
      }
      return "Ação desconhecida. Use: ler, abrir, responder, botao, limpar ou limpar_todas.";
    } catch (Exception e) {
      return "Erro com a notificação: " + e.getMessage();
    }
  }

  private static String listar(Context c, AvisoService s) {
    StatusBarNotification[] ativas = s.getActiveNotifications();
    List<StatusBarNotification> ordem = new ArrayList<>();
    if (ativas != null) for (StatusBarNotification sbn : ativas) {
      Notification n = sbn.getNotification();
      if (sbn.getPackageName().equals(c.getPackageName())) continue;
      if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) continue;
      if (titulo(n).isEmpty() && corpo(n).isEmpty()) continue;
      ordem.add(sbn);
    }
    ordem.sort((x, y) -> Long.compare(y.getPostTime(), x.getPostTime()));
    if (ordem.size() > MAX) ordem = new ArrayList<>(ordem.subList(0, MAX));
    StringBuilder sb = new StringBuilder();
    long agora = System.currentTimeMillis();
    synchronized (lista) {
      lista.clear();
      lista.addAll(ordem);
      for (int i = 0; i < lista.size(); i++) {
        StatusBarNotification sbn = lista.get(i);
        Notification n = sbn.getNotification();
        long min = Math.max(0, (agora - sbn.getPostTime()) / 60000);
        sb.append('[').append(i).append("] ").append(app(c, sbn.getPackageName())).append(": ").append(titulo(n));
        String corpo = corpo(n);
        if (!corpo.isEmpty()) sb.append(" - ").append(corpo);
        sb.append(min < 1 ? " (agora)" : min < 60 ? " (há " + min + " min)" : " (há " + min / 60 + " h)");
        if (sbn.isOngoing()) sb.append(" (fixa)");
        List<String> botoes = new ArrayList<>();
        for (Notification.Action ac : acoes(n)) if (ac.title != null) botoes.add(ac.title.toString());
        if (!botoes.isEmpty()) sb.append(" {botões: ").append(String.join(", ", botoes)).append('}');
        sb.append('\n');
      }
    }
    return sb.length() == 0 ? "Nenhuma notificação na barra." : sb.toString();
  }

  private static StatusBarNotification pegar(int i) {
    synchronized (lista) {
      return i >= 0 && i < lista.size() ? lista.get(i) : null;
    }
  }

  private static List<Notification.Action> acoes(Notification n) {
    return n.actions == null ? new ArrayList<>() : Arrays.asList(n.actions);
  }

  private static String titulo(Notification n) {
    CharSequence t = n.extras == null ? null : n.extras.getCharSequence(Notification.EXTRA_TITLE);
    return t == null ? "" : curto(t.toString(), 80);
  }

  private static String corpo(Notification n) {
    if (n.extras == null) return "";
    CharSequence t = n.extras.getCharSequence(Notification.EXTRA_BIG_TEXT);
    if (t == null) t = n.extras.getCharSequence(Notification.EXTRA_TEXT);
    CharSequence[] linhas = n.extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
    if (linhas != null && linhas.length > 0) {
      List<String> ls = new ArrayList<>();
      for (int i = Math.max(0, linhas.length - 3); i < linhas.length; i++) ls.add(String.valueOf(linhas[i]));
      t = String.join(" | ", ls);
    }
    return t == null ? "" : curto(t.toString(), 200);
  }

  private static String curto(String s, int max) {
    s = s.replace('\n', ' ').trim();
    return s.length() > max ? s.substring(0, max) + "…" : s;
  }

  private static String app(Context c, String pacote) {
    try {
      PackageManager pm = c.getPackageManager();
      return pm.getApplicationLabel(pm.getApplicationInfo(pacote, 0)).toString();
    } catch (Exception e) {
      return pacote;
    }
  }

  /** Dispara o botão/abertura da notificação; no Android 14+ pede licença para abrir a tela do app. */
  private static void enviar(Context c, PendingIntent pi, Intent preenchido) throws Exception {
    if (Build.VERSION.SDK_INT >= 34) {
      ActivityOptions o = ActivityOptions.makeBasic();
      o.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
      pi.send(c, 0, preenchido, null, null, null, o.toBundle());
    } else {
      pi.send(c, 0, preenchido);
    }
  }
}
