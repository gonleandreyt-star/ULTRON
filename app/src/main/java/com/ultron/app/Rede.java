package com.ultron.app;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.RouteInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.FileReader;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// VARREDURA DE REDE: "quem está no meu Wi-Fi?". Varre a rede da casa, lista os aparelhos conectados e tenta dizer o
// que é cada um (roteador, iPhone, TV/Chromecast, computador, câmera, impressora, PlayStation). Com a vigia ligada,
// confere de hora em hora e avisa quando aparece um aparelho desconhecido.
// Comandos: "quem está no meu wi-fi", "varredura de rede", "o aparelho 3 é a TV da sala", "vigia a rede",
// "para de vigiar a rede", "esquece os aparelhos da rede".
public class Rede {
  private static final String U = "^(?:(?:ultron|jarvis)[,\\s]+)?(?:por favor[,\\s]+)?";
  private static final Pattern VARRER = Pattern.compile("\\b(?:quem (?:esta|ta|tem) (?:no|na|conectado (?:no|na)) (?:meu |minha )?(?:wi[ -]?fi|wifi|rede|internet)|"
      + "varredura (?:de|da|na) rede|escaneia (?:a|minha) rede|(?:aparelhos|dispositivos) (?:conectados|na rede|no wi[ -]?fi)|"
      + "quantos aparelhos (?:tem|estao) (?:no|na) (?:wi[ -]?fi|rede))\\b");
  private static final Pattern NOMEAR = Pattern.compile(U + "(?:o )?(?:aparelho|dispositivo|numero) (\\d{1,3}) (?:e|eh|se chama) (?:o |a |meu |minha )?(.+?)[.!]*$");
  private static final Pattern VIGIA = Pattern.compile(U + "(vigia|vigie|monitora|monitore|para de vigiar|pare de vigiar|desliga a vigia de|"
      + "liga a vigia de|ativa a vigia de|desativa a vigia de) (?:a |da )?(?:minha )?(?:rede|wi[ -]?fi)[.!]*$");
  private static final Pattern ESQUECER = Pattern.compile(U + "(?:esquece|esqueca|limpa|zera) (?:os )?(?:aparelhos|dispositivos) (?:da|de) (?:rede|wi[ -]?fi)[.!]*$");
  private static final int[] PORTAS = {80, 443, 62078, 8008, 8009, 8080, 554, 445, 139, 7000, 9100, 9295, 5555, 1900, 53};
  private static final String VIGIAR = "com.ultron.app.REDE_VIGIAR";

  static class Aparelho {
    String ip, host = "", mac = "", tipo = "aparelho";
    List<Integer> portas = new ArrayList<>();

    String chave() {
      if (!mac.isEmpty()) return "mac:" + mac;
      if (!host.isEmpty() && !host.equals(ip)) return "host:" + host.toLowerCase();
      return "ip:" + ip + "|" + tipo;
    }
  }

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("jarvis", Context.MODE_PRIVATE);
  }

  // ---------- comandos ----------
  static String comando(Context c, String fala) {
    String t = Abridor.normalizar(fala.trim());
    Matcher m = NOMEAR.matcher(t);
    if (m.find()) return nomear(c, Integer.parseInt(m.group(1)), m.group(2).trim());
    m = VIGIA.matcher(t);
    if (m.find()) {
      boolean ligar = !m.group(1).matches("para de vigiar|pare de vigiar|desliga a vigia de|desativa a vigia de");
      prefs(c).edit().putBoolean("rede_vigia", ligar).apply();
      agendar(c);
      return ligar ? "Vigia da rede ligada. Confiro o Wi-Fi de hora em hora e aviso se entrar um aparelho desconhecido."
          : "Vigia da rede desligada.";
    }
    if (ESQUECER.matcher(t).find()) {
      prefs(c).edit().remove("rede_conhecidos").remove("rede_nomes").remove("rede_ultima").apply();
      return "Esqueci os aparelhos da rede. A próxima varredura vira a nova referência.";
    }
    if (!VARRER.matcher(t).find()) return null;
    String r = Ambiente.foraDaTela(() -> relatorio(c), 40000);
    return r == null ? "A varredura demorou demais. Confira se está no Wi-Fi e tente de novo." : r;
  }

  private static String relatorio(Context c) {
    List<Aparelho> lista = varrer(c);
    if (lista == null) return "Você não está conectado a um Wi-Fi agora.";
    JSONObject conhecidos = json(c, "rede_conhecidos");
    JSONObject nomes = json(c, "rede_nomes");
    boolean primeira = conhecidos.length() == 0;
    JSONArray ultima = new JSONArray();
    StringBuilder sb = new StringBuilder();
    int novos = 0;
    for (int i = 0; i < lista.size(); i++) {
      Aparelho a = lista.get(i);
      String k = a.chave();
      boolean novo = !primeira && !conhecidos.has(k);
      if (novo) novos++;
      try {
        conhecidos.put(k, System.currentTimeMillis());
        ultima.put(k);
      } catch (Exception ignorado) {
      }
      String nome = nomes.optString(k, "");
      sb.append("\n").append(i + 1).append(". ").append(nome.isEmpty() ? a.tipo : nome + " (" + a.tipo + ")")
          .append(a.host.isEmpty() || a.host.equals(a.ip) ? "" : " · " + a.host).append(" · ").append(a.ip)
          .append(novo ? " · NOVO" : "");
    }
    prefs(c).edit().putString("rede_conhecidos", conhecidos.toString()).putString("rede_ultima", ultima.toString()).apply();
    String topo = lista.size() + (lista.size() == 1 ? " aparelho" : " aparelhos") + " no seu Wi-Fi.";
    if (primeira) topo += " Marquei todos como conhecidos; daqui para frente aviso quem for novo.";
    else if (novos > 0) topo += " Atenção: " + novos + (novos == 1 ? " aparelho que eu nunca vi." : " aparelhos que eu nunca vi.");
    else topo += " Nenhum desconhecido.";
    topo += " Para dar nome, diga \"o aparelho 3 é a TV da sala\".";
    Proativo.notificar(c, 6700, "Varredura de rede", topo + sb, new Intent(c, MainActivity.class));
    return topo + sb;
  }

  private static String nomear(Context c, int n, String nome) {
    try {
      JSONArray ultima = new JSONArray(prefs(c).getString("rede_ultima", "[]"));
      if (n < 1 || n > ultima.length()) return "Não tenho o aparelho " + n + ". Peça uma varredura de rede primeiro.";
      JSONObject nomes = json(c, "rede_nomes");
      nomes.put(ultima.getString(n - 1), nome);
      prefs(c).edit().putString("rede_nomes", nomes.toString()).apply();
      return "Certo. O aparelho " + n + " agora é \"" + nome + "\".";
    } catch (Exception e) {
      return "Não consegui dar o nome. Faça uma varredura de rede e tente de novo.";
    }
  }

  private static JSONObject json(Context c, String k) {
    try {
      return new JSONObject(prefs(c).getString(k, "{}"));
    } catch (Exception e) {
      return new JSONObject();
    }
  }

  // ---------- a varredura ----------
  /** Varre a sub-rede do Wi-Fi. Devolve null se não estiver no Wi-Fi. Rode fora da tela. */
  static List<Aparelho> varrer(Context c) {
    ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
    if (cm == null) return null;
    Network rede = null;
    for (Network n : cm.getAllNetworks()) {
      NetworkCapabilities cap = cm.getNetworkCapabilities(n);
      if (cap != null && cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) rede = n;
    }
    if (rede == null) return null;
    LinkProperties lp = cm.getLinkProperties(rede);
    if (lp == null) return null;
    byte[] meu = null;
    int prefixo = 24;
    for (LinkAddress la : lp.getLinkAddresses()) {
      if (la.getAddress() instanceof Inet4Address) {
        meu = la.getAddress().getAddress();
        prefixo = la.getPrefixLength();
      }
    }
    if (meu == null) return null;
    String roteador = "";
    for (RouteInfo r : lp.getRoutes()) {
      if (r.isDefaultRoute() && r.getGateway() instanceof Inet4Address) roteador = r.getGateway().getHostAddress();
    }
    final String meuIp = ipTexto(meu);
    // redes maiores que /24 (raro em casa): varre só o /24 do próprio celular
    final String base = (meu[0] & 255) + "." + (meu[1] & 255) + "." + (meu[2] & 255) + ".";
    final List<Aparelho> achados = Collections.synchronizedList(new ArrayList<>());
    ExecutorService pool = Executors.newFixedThreadPool(48);
    final String gw = roteador;
    for (int i = 1; i < 255; i++) {
      final String ip = base + i;
      pool.execute(() -> {
        Aparelho a = sondar(ip);
        if (a == null && !ip.equals(meuIp) && !ip.equals(gw)) return;
        if (a == null) a = new Aparelho();
        a.ip = ip;
        achados.add(a);
      });
    }
    pool.shutdown();
    try {
      pool.awaitTermination(30, TimeUnit.SECONDS);
    } catch (InterruptedException ignorado) {
    }
    pool.shutdownNow();
    Map<String, String> arp = arp();
    List<Aparelho> lista;
    synchronized (achados) {
      lista = new ArrayList<>(achados);
    }
    ExecutorService nomes = Executors.newFixedThreadPool(16);
    for (Aparelho a : lista) {
      nomes.execute(() -> {
        try {
          String h = InetAddress.getByName(a.ip).getCanonicalHostName();
          if (h != null && !h.equals(a.ip)) a.host = h.replaceAll("\\.(lan|home|local|localdomain)$", "");
        } catch (Exception ignorado) {
        }
      });
    }
    nomes.shutdown();
    try {
      nomes.awaitTermination(6, TimeUnit.SECONDS);
    } catch (InterruptedException ignorado) {
    }
    for (Aparelho a : lista) {
      if (arp.containsKey(a.ip)) a.mac = arp.get(a.ip);
      a.tipo = a.ip.equals(meuIp) ? "este celular" : a.ip.equals(gw) ? "roteador" : adivinhar(a);
    }
    lista.sort((x, y) -> Integer.compare(ultimo(x.ip), ultimo(y.ip)));
    return lista;
  }

  private static String ipTexto(byte[] b) {
    return (b[0] & 255) + "." + (b[1] & 255) + "." + (b[2] & 255) + "." + (b[3] & 255);
  }

  private static int ultimo(String ip) {
    try {
      return Integer.parseInt(ip.substring(ip.lastIndexOf('.') + 1));
    } catch (Exception e) {
      return 0;
    }
  }

  /** Responde se tem alguém no IP: ping (o Android usa a porta 7; "recusado" também conta) e portas comuns.
   *  Primeiro uma checagem rápida; só quem respondeu tem todas as portas testadas (para adivinhar o que é). */
  private static Aparelho sondar(String ip) {
    boolean vivo = false;
    try {
      vivo = InetAddress.getByName(ip).isReachable(600);
    } catch (Exception ignorado) {
    }
    if (!vivo) for (int p : new int[]{80, 443, 62078, 8008, 445, 9295}) {
      if (tentar(ip, p, 150) != 0) {
        vivo = true;
        break;
      }
    }
    if (!vivo) return null;
    Aparelho a = new Aparelho();
    for (int p : PORTAS) if (p != 1900 && p != 53 && tentar(ip, p, 250) == 1) a.portas.add(p);
    return a;
  }

  /** 1 = porta aberta, -1 = recusou (mas o aparelho existe), 0 = ninguém respondeu. */
  private static int tentar(String ip, int porta, int ms) {
    try (Socket s = new Socket()) {
      s.connect(new InetSocketAddress(ip, porta), ms);
      return 1;
    } catch (java.net.ConnectException e) {
      // "recusou" prova que o aparelho existe; "sem rota" (ninguém no IP) também vem como ConnectException
      String m = e.getMessage() == null ? "" : e.getMessage().toLowerCase();
      return m.contains("refused") ? -1 : 0;
    } catch (Exception ignorado) {
      return 0;
    }
  }

  private static String adivinhar(Aparelho a) {
    String h = a.host.toLowerCase();
    List<Integer> p = a.portas;
    if (p.contains(9295) || h.contains("ps4") || h.contains("ps5") || h.contains("playstation")) return "PlayStation";
    if (p.contains(62078) || h.contains("iphone") || h.contains("ipad")) return "iPhone ou iPad";
    if (h.contains("android") || h.contains("galaxy") || h.contains("redmi") || h.contains("xiaomi") || h.contains("motorola")
        || h.contains("moto-") || p.contains(5555)) return "celular Android";
    if (p.contains(8008) || p.contains(8009) || h.contains("tv") || h.contains("chromecast") || h.contains("roku")) return "TV ou Chromecast";
    if (p.contains(9100) || h.contains("print") || h.contains("epson") || h.contains("hp")) return "impressora";
    if (p.contains(554) || h.contains("cam") || h.contains("ipc")) return "câmera";
    if (p.contains(445) || p.contains(139) || h.contains("desktop") || h.contains("laptop") || h.contains("pc")) return "computador";
    if (p.contains(7000) || h.contains("mac")) return "aparelho Apple";
    if (h.contains("echo") || h.contains("alexa") || h.contains("google-home") || h.contains("nest")) return "assistente de voz";
    if (h.contains("esp") || h.contains("tuya") || h.contains("smart") || h.contains("lamp")) return "aparelho inteligente";
    return "aparelho";
  }

  /** Tabela ARP: só funciona em Androids antigos; nos novos vem vazia e tudo bem. */
  private static Map<String, String> arp() {
    Map<String, String> m = new HashMap<>();
    try (BufferedReader br = new BufferedReader(new FileReader("/proc/net/arp"))) {
      String l = br.readLine();
      while ((l = br.readLine()) != null) {
        String[] p = l.trim().split("\\s+");
        if (p.length >= 4 && !p[3].equals("00:00:00:00:00:00")) m.put(p[0], p[3]);
      }
    } catch (Exception ignorado) {
    }
    return m;
  }

  // ---------- vigia de hora em hora ----------
  static void agendar(Context c) {
    AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
    if (am == null) return;
    PendingIntent p = PendingIntent.getBroadcast(c, 6701, new Intent(c, Vigia.class).setAction(VIGIAR),
        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    am.cancel(p);
    if (prefs(c).getBoolean("rede_vigia", false)) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + 3600000L, p);
  }

  public static class Vigia extends BroadcastReceiver {
    @Override
    public void onReceive(Context contexto, Intent i) {
      final Context c = contexto.getApplicationContext();
      final PendingResult fim = goAsync();
      new Thread(() -> {
        try {
          if (!prefs(c).getBoolean("rede_vigia", false)) return;
          List<Aparelho> lista = varrer(c);
          if (lista == null) return;
          JSONObject conhecidos = json(c, "rede_conhecidos");
          if (conhecidos.length() == 0) {
            for (Aparelho a : lista) conhecidos.put(a.chave(), System.currentTimeMillis());
            prefs(c).edit().putString("rede_conhecidos", conhecidos.toString()).apply();
            return;
          }
          List<String> novos = new ArrayList<>();
          for (Aparelho a : lista) {
            if (conhecidos.has(a.chave())) continue;
            novos.add(a.tipo + (a.host.isEmpty() || a.host.equals(a.ip) ? "" : " " + a.host) + " (" + a.ip + ")");
            conhecidos.put(a.chave(), System.currentTimeMillis());
          }
          prefs(c).edit().putString("rede_conhecidos", conhecidos.toString()).apply();
          if (novos.isEmpty()) return;
          String frase = (novos.size() == 1 ? "Entrou um aparelho desconhecido no seu Wi-Fi: " : "Entraram aparelhos desconhecidos no seu Wi-Fi: ")
              + String.join(", ", novos) + ". Se não for de ninguém da casa, troque a senha do Wi-Fi.";
          Proativo.notificar(c, 6702, "Intruso no Wi-Fi?", frase, new Intent(c, MainActivity.class));
          if (!Fantasma.ativo(c)) Proativo.dizer(c, frase, () -> { });
        } catch (Exception ignorado) {
        } finally {
          agendar(c);
          fim.finish();
        }
      }).start();
    }
  }
}
