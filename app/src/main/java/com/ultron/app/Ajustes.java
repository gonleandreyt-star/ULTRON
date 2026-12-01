package com.ultron.app;

import android.app.NotificationManager;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Configurações do celular por voz: brilho, não perturbe, rotação, tempo de tela direto pelo Android;
// Wi-Fi, Bluetooth, dados, modo avião, localização etc. pelo painel rápido (com o controle de apps).
public class Ajustes {
  private static final Pattern NUMERO = Pattern.compile("(\\d{1,4})");

  // nome falado -> nomes do botão no painel rápido (sem acento, minúsculo)
  private static final String[][] BLOCOS = {
      {"Wi-Fi", "wifi", "wlan", "wi fi"},
      {"Bluetooth", "bluetooth"},
      {"dados móveis", "dados moveis", "dados", "rede movel", "mobile data", "internet movel"},
      {"modo avião", "modo aviao", "aviao", "airplane mode"},
      {"localização", "localizacao", "gps", "local"},
      {"ponto de acesso", "ponto de acesso", "hotspot", "roteador portatil", "compartilhar internet"},
      {"economia de bateria", "economia de bateria", "economizar bateria", "economia de energia", "economia"},
      {"NFC", "nfc"},
      {"modo escuro", "modo escuro", "tema escuro", "escuro"},
      {"lanterna", "lanterna"},
  };

  static String ajustar(Context c, String config, String valor) {
    String k = Controle.chave(config);
    String v = Controle.chave(valor);
    Boolean ligar = v.matches("^(liga|ligar|ligado|ativa|ativar|ativado|on|sim|true).*") ? Boolean.TRUE
        : v.matches("^(desliga|desligar|desligado|desativa|desativar|desativado|off|nao|false).*") ? Boolean.FALSE : null;
    try {
      if (k.contains("brilho")) return brilho(c, v);
      if (k.contains("perturbe") || k.contains("silencio total")) return naoPerturbe(c, ligar);
      if (k.contains("rotac") || k.contains("girar")) return rotacao(c, ligar);
      if (k.contains("tempo de tela") || k.contains("apagar a tela") || k.contains("tela apaga")) return tempoTela(c, v);
      for (String[] b : BLOCOS) {
        for (int i = 1; i < b.length; i++) {
          if (k.contains(b[i])) {
            String[] nomes = new String[b.length - 1];
            System.arraycopy(b, 1, nomes, 0, nomes.length);
            String r = Controle.bloco(nomes, ligar, b[0]);
            return r != null ? r : Controle.pedirPermissao(c);
          }
        }
      }
      return "Configuração desconhecida. Use: wifi, bluetooth, dados, aviao, localizacao, ponto de acesso, economia de "
          + "bateria, nfc, modo escuro, lanterna, brilho, nao perturbe, rotacao ou tempo de tela.";
    } catch (Exception e) {
      return "Erro ao mudar a configuração: " + e.getMessage();
    }
  }

  // ---------- precisam da permissão "Modificar configurações do sistema" ----------
  private static String semPermissaoSistema(Context c) {
    if (Settings.System.canWrite(c)) return null;
    abrir(c, new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + c.getPackageName())));
    return "Preciso da permissão 'Modificar configurações do sistema'. Abri a tela: o chefe ativa para o ULTRON e pede de novo.";
  }

  private static String brilho(Context c, String v) {
    String falta = semPermissaoSistema(c);
    if (falta != null) return falta;
    ContentResolver r = c.getContentResolver();
    if (v.contains("auto")) {
      Settings.System.putInt(r, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC);
      return "Brilho automático ligado.";
    }
    int atual = Math.round(Settings.System.getInt(r, Settings.System.SCREEN_BRIGHTNESS, 128) * 100 / 255f);
    int alvo;
    Matcher m = NUMERO.matcher(v);
    if (m.find()) alvo = Integer.parseInt(m.group(1));
    else if (v.contains("max")) alvo = 100;
    else if (v.contains("min")) alvo = 5;
    else if (v.matches(".*(aument|sobe|mais|clare).*")) alvo = atual + 20;
    else if (v.matches(".*(diminu|abaix|baix|menos|escure).*")) alvo = atual - 20;
    else return "Diga o brilho em porcentagem, ou aumentar, diminuir, máximo, mínimo ou automático.";
    alvo = Math.max(1, Math.min(100, alvo));
    Settings.System.putInt(r, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
    Settings.System.putInt(r, Settings.System.SCREEN_BRIGHTNESS, Math.max(1, Math.round(alvo * 255 / 100f)));
    return "Brilho em " + alvo + "%.";
  }

  private static String rotacao(Context c, Boolean ligar) {
    String falta = semPermissaoSistema(c);
    if (falta != null) return falta;
    ContentResolver r = c.getContentResolver();
    boolean agora = Settings.System.getInt(r, Settings.System.ACCELEROMETER_ROTATION, 0) == 1;
    boolean novo = ligar == null ? !agora : ligar;
    Settings.System.putInt(r, Settings.System.ACCELEROMETER_ROTATION, novo ? 1 : 0);
    return novo ? "Rotação automática ligada." : "Rotação automática desligada.";
  }

  private static String tempoTela(Context c, String v) {
    String falta = semPermissaoSistema(c);
    if (falta != null) return falta;
    Matcher m = NUMERO.matcher(v);
    if (!m.find()) return "Diga quanto tempo, por exemplo 30 segundos ou 2 minutos.";
    int n = Integer.parseInt(m.group(1));
    int ms = v.contains("min") ? n * 60_000 : n * 1000;
    ms = Math.max(15_000, Math.min(30 * 60_000, ms));
    Settings.System.putInt(c.getContentResolver(), Settings.System.SCREEN_OFF_TIMEOUT, ms);
    return "A tela agora apaga depois de " + (ms >= 60_000 ? ms / 60_000 + " minuto(s)." : ms / 1000 + " segundos.");
  }

  // ---------- não perturbe ----------
  private static String naoPerturbe(Context c, Boolean ligar) {
    NotificationManager nm = c.getSystemService(NotificationManager.class);
    if (nm == null || !nm.isNotificationPolicyAccessGranted()) {
      // sem a permissão, tenta pelo painel rápido
      String r = Controle.bloco(new String[]{"nao perturbe", "nao incomodar", "do not disturb"}, ligar, "não perturbe");
      if (r != null) return r;
      abrir(c, new Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS));
      return "Preciso do acesso 'Não perturbe'. Abri a tela: o chefe ativa para o ULTRON e pede de novo.";
    }
    boolean agora = nm.getCurrentInterruptionFilter() != NotificationManager.INTERRUPTION_FILTER_ALL;
    boolean novo = ligar == null ? !agora : ligar;
    nm.setInterruptionFilter(novo ? NotificationManager.INTERRUPTION_FILTER_PRIORITY : NotificationManager.INTERRUPTION_FILTER_ALL);
    return novo ? "Não perturbe ligado." : "Não perturbe desligado.";
  }

  private static void abrir(Context c, Intent i) {
    try {
      i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
      c.startActivity(i);
    } catch (Exception ignorado) {
      // tela indisponível neste celular
    }
  }
}
