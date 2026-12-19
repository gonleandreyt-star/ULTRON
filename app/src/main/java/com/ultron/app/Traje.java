package com.ultron.app;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.os.PowerManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

// STATUS DO TRAJE: "Ultron, status." Diagnóstico do celular como o Jarvis faz com a armadura:
// bateria, temperatura, armazenamento, memória, rede, há quanto tempo está ligado, e recomendações.
// Aparece também como painel de barras embaixo da fala (as que estão ruins piscam).
public class Traje {
  private static final Pattern PEDIDO = Pattern.compile("^(?:(?:ultron|jarvis)[,\\s]+)?(?:me (?:da|de|passa|mostra) (?:o |um )?)?"
      + "(?:status|relatorio de status|status do (?:traje|sistema|celular|aparelho)|diagnostico(?: do (?:traje|sistema|celular))?|"
      + "como (?:esta|ta) o (?:celular|aparelho|sistema|traje)|checagem (?:geral|do sistema))[.!?]*$");

  static String comando(Context c, String fala) {
    if (!PEDIDO.matcher(Abridor.normalizar(fala.trim())).find()) return null;
    return relatorio(c);
  }

  static String relatorio(Context c) {
    Intent b = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
    int bat = Hud.bateria(c);
    boolean carregando = Hud.carregando(c);
    float temp = b == null ? 0 : b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f;
    int saude = b == null ? BatteryManager.BATTERY_HEALTH_UNKNOWN : b.getIntExtra(BatteryManager.EXTRA_HEALTH, 0);
    long[] disco = Hud.disco();
    int ram = Hud.memoria(c);
    String rede = Hud.rede(c);
    int sinal = sinalWifi(c, rede);
    PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
    boolean economia = pm != null && pm.isPowerSaveMode();

    // ---- painel
    Grafico.Dados d = new Grafico.Dados();
    d.titulo = "Diagnóstico do traje";
    List<String> rot = new ArrayList<>();
    List<Float> val = new ArrayList<>();
    List<String> txt = new ArrayList<>();
    List<Boolean> al = new ArrayList<>();
    rot.add("Energia");
    val.add(bat / 100f);
    txt.add(bat + "%" + (carregando ? " ⚡" : ""));
    al.add(bat <= 15 && !carregando);
    rot.add("Temperatura");
    val.add(Math.min(1f, Math.max(0f, (temp - 20f) / 30f)));
    txt.add(String.format(Locale.ROOT, "%.0f°C", temp));
    al.add(temp >= 42);
    rot.add("Armazenam.");
    val.add(disco[0] / 100f);
    txt.add(disco[1] + " GB livre");
    al.add(disco[0] >= 92);
    rot.add("Memória");
    val.add(ram / 100f);
    txt.add(ram + "%");
    al.add(ram >= 90);
    if (sinal >= 0) {
      rot.add("Sinal Wi-Fi");
      val.add(sinal / 4f);
      txt.add(sinal + "/4");
      al.add(sinal <= 1);
    }
    d.rotulos = rot.toArray(new String[0]);
    d.valores = new float[val.size()];
    d.textos = txt.toArray(new String[0]);
    d.alerta = new boolean[al.size()];
    for (int i = 0; i < val.size(); i++) {
      d.valores[i] = val.get(i);
      d.alerta[i] = al.get(i);
    }
    Grafico.pendente = d;

    // ---- a fala
    StringBuilder s = new StringBuilder("Diagnóstico completo, chefe. ");
    s.append("Energia em ").append(bat).append("%").append(carregando ? ", carregando" : "").append(". ");
    s.append(String.format(Locale.ROOT, "Temperatura interna %.0f graus. ", temp));
    s.append("Armazenamento ").append(disco[0]).append("% ocupado, ").append(disco[1]).append(" gigas livres. ");
    s.append("Memória em ").append(ram).append("%. ");
    s.append("Rede: ").append(rede.toLowerCase(Tela.BR)).append(sinal >= 0 ? ", sinal " + sinal + " de 4" : "").append(". ");
    s.append("Ligado há ").append(Hud.ligadoHa().toLowerCase(Tela.BR)).append(". ");

    List<String> rec = new ArrayList<>();
    if (temp >= 42) rec.add("estou superaquecendo: tire da capa, pare jogos e não carregue agora");
    else if (temp >= 38) rec.add("temperatura um pouco alta, vale dar uma pausa no uso pesado");
    if (bat <= 15 && !carregando) rec.add(economia ? "a economia de bateria já está ligada, mas procure uma tomada" : "ligue a economia de bateria ou me carregue");
    if (disco[0] >= 92) rec.add("armazenamento quase cheio: apague vídeos ou limpe o cache do WhatsApp");
    if (ram >= 90) rec.add("memória no limite: feche apps abertos que não está usando");
    if (sinal >= 0 && sinal <= 1) rec.add("Wi-Fi fraco, chegue mais perto do roteador");
    if (saude == BatteryManager.BATTERY_HEALTH_OVERHEAT || saude == BatteryManager.BATTERY_HEALTH_DEAD)
      rec.add("o sistema avisa que a bateria está com problema de saúde");
    if (rec.isEmpty()) s.append("Todos os sistemas nominais. A armadura está pronta.");
    else s.append("Recomendação: ").append(String.join("; ", rec)).append(".");
    return s.toString();
  }

  /** Sinal do Wi-Fi de 0 a 4, ou -1 se não está no Wi-Fi. */
  @SuppressWarnings("deprecation")
  private static int sinalWifi(Context c, String rede) {
    if (!"WI-FI".equals(rede)) return -1;
    try {
      WifiManager wm = (WifiManager) c.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
      if (wm == null) return -1;
      int rssi = wm.getConnectionInfo().getRssi();
      return WifiManager.calculateSignalLevel(rssi, 5);
    } catch (Exception e) {
      return -1;
    }
  }
}
