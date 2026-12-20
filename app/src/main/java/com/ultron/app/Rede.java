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
import android.net.wifi.WifiManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.FileReader;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// VARREDURA DE REDE: "quem está no meu Wi-Fi?". Lista os aparelhos conectados AGORA e também os que já foram vistos
// antes e estão fora (com a última vez que apareceram), e tenta dizer o que é cada um (roteador, iPhone, Android,
// TV/Chromecast, computador, câmera, impressora, PlayStation).
// Como acha: chama os aparelhos pelos protocolos com que eles se anunciam sozinhos (SSDP/UPnP das TVs e consoles,
// mDNS/Bonjour de iPhone, Chromecast e impressoras, NetBIOS dos computadores) e bate em portas comuns de todos os
// endereços de uma vez, num único fio leve (sem dezenas de tarefas pesando o celular). Duas rodadas.
// Aparelho dormindo pode não responder: a lista completa mesmo só o roteador tem.
// Comandos: "quem está no meu wi-fi", "varredura de rede", "o aparelho 3 é a TV da sala", "vigia a rede",
// "para de vigiar a rede", "esquece os aparelhos da rede".
public class Rede {
  private static final Locale BR = new Locale("pt", "BR");
  private static final String U = "^(?:(?:ultron|jarvis)[,\\s]+)?(?:por favor[,\\s]+)?";
  private static final Pattern VARRER = Pattern.compile("\\b(?:quem (?:esta|ta|tem) (?:no|na|conectado (?:no|na)) (?:meu |minha )?(?:wi[ -]?fi|wifi|rede|internet)|"
      + "varredura (?:de|da|na) rede|escaneia (?:a|minha) rede|(?:aparelhos|dispositivos) (?:conectados|na rede|no wi[ -]?fi)|"
      + "quantos aparelhos (?:tem|estao) (?:no|na) (?:wi[ -]?fi|rede))\\b");
  private static final Pattern NOMEAR = Pattern.compile(U + "(?:o )?(?:aparelho|dispositivo|numero) (\\d{1,3}) (?:e|eh|se chama) (?:o |a |meu |minha )?(.+?)[.!]*$");
  private static final Pattern VIGIA = Pattern.compile(U + "(vigia|vigie|monitora|monitore|para de vigiar|pare de vigiar|desliga a vigia de|"
      + "liga a vigia de|ativa a vigia de|desativa a vigia de) (?:a |da )?(?:minha )?(?:rede|wi[ -]?fi)[.!]*$");
  private static final Pattern ESQUECER = Pattern.compile(U + "(?:esquece|esqueca|limpa|zera) (?:os )?(?:aparelhos|dispositivos) (?:da|de) (?:rede|wi[ -]?fi)[.!]*$");
  private static final int[] PORTAS = {80, 443, 62078, 8008, 8009, 445, 9295, 7000, 554, 8080, 5555, 9100, 139, 8443};
  private static final int[] PORTAS_RAPIDAS = {80, 443, 62078, 8008, 445};
  private static final String VIGIAR = "com.ultron.app.REDE_VIGIAR";
  private static volatile boolean varrendo = false;

  static class Aparelho {
    String ip, host = "", nome = "", mac = "", tipo = "aparelho", pista = "";
    List<Integer> portas = new ArrayList<>();

    /** Identidade que sobrevive entre varreduras: o nome que o aparelho anuncia; sem nome, o IP. */
    String chave() {
      if (!mac.isEmpty()) return "mac:" + mac;
      String n = !nome.isEmpty() ? nome : host;
      if (!n.isEmpty() && !n.equals(ip)) return "nome:" + n.toLowerCase(Locale.ROOT);
      return "ip:" + ip;
    }

    String descricao() {
      String n = !nome.isEmpty() ? nome : host.equals(ip) ? "" : host;
      return tipo + (n.isEmpty() ? "" : " · " + n);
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
      prefs(c).edit().remove("rede_conhecidos").remove("rede_nomes").remove("rede_ultima").remove("rede_info").apply();
      return "Esqueci os aparelhos da rede. A próxima varredura vira a nova referência.";
    }
    if (!VARRER.matcher(t).find()) return null;
    if (varrendo) return "Já estou varrendo a rede, um instante.";
    String r = Ambiente.foraDaTela(() -> relatorio(c), 45000);
    return r == null ? "A varredura demorou demais. Confira se está no Wi-Fi e tente de novo." : r;
  }

  private static String relatorio(Context c) {
    List<Aparelho> lista = varrer(c);
    if (lista == null) return "Você não está conectado a um Wi-Fi agora.";
    JSONObject conhecidos = json(c, "rede_conhecidos");
    JSONObject info = json(c, "rede_info");
    JSONObject nomes = json(c, "rede_nomes");
    boolean primeira = conhecidos.length() == 0;
    long agora = System.currentTimeMillis();
    JSONArray ultima = new JSONArray();
    StringBuilder sb = new StringBuilder("\nCONECTADOS AGORA:");
    int novos = 0, n = 0;
    List<String> agoraChaves = new ArrayList<>();
    for (Aparelho a : lista) {
      String k = a.chave();
      agoraChaves.add(k);
      if (!k.startsWith("ip:") && conhecidos.has("ip:" + a.ip)) { // antes era só o IP; agora sabemos o nome: junta os dois
        conhecidos.remove("ip:" + a.ip);
        info.remove("ip:" + a.ip);
        if (nomes.has("ip:" + a.ip) && !nomes.has(k)) try {
          nomes.put(k, nomes.optString("ip:" + a.ip));
        } catch (Exception ignorado) {
        }
      }
      boolean novo = !primeira && !conhecidos.has(k);
      if (novo) novos++;
      try {
        conhecidos.put(k, agora);
        info.put(k, a.descricao() + " · " + a.ip);
      } catch (Exception ignorado) {
      }
      ultima.put(k);
      n++;
      String nome = nomes.optString(k, "");
      sb.append("\n").append(n).append(". ").append(nome.isEmpty() ? a.descricao() : nome + " (" + a.descricao() + ")")
          .append(" · ").append(a.ip).append(novo ? " · NOVO" : "");
    }
    // os que já passaram pela rede e não responderam agora (fora de casa, desligados ou dormindo)
    List<String[]> fora = new ArrayList<>();
    for (Iterator<String> it = conhecidos.keys(); it.hasNext(); ) {
      String k = it.next();
      if (agoraChaves.contains(k)) continue;
      fora.add(new String[]{k, String.valueOf(conhecidos.optLong(k))});
    }
    fora.sort((x, y) -> Long.compare(Long.parseLong(y[1]), Long.parseLong(x[1])));
    if (!fora.isEmpty()) sb.append("\n\nJÁ VISTOS, FORA AGORA (ou dormindo):");
    for (String[] f : fora) {
      n++;
      ultima.put(f[0]);
      String nome = nomes.optString(f[0], "");
      String d = info.optString(f[0], f[0].replaceFirst("^\\w+:", ""));
      sb.append("\n").append(n).append(". ").append(nome.isEmpty() ? d : nome + " (" + d + ")")
          .append(" · visto ").append(quando(Long.parseLong(f[1])));
    }
    prefs(c).edit().putString("rede_conhecidos", conhecidos.toString()).putString("rede_info", info.toString())
        .putString("rede_nomes", nomes.toString()).putString("rede_ultima", ultima.toString()).apply();
    String topo = lista.size() + (lista.size() == 1 ? " aparelho respondendo" : " aparelhos respondendo") + " no Wi-Fi agora"
        + (fora.isEmpty() ? "." : ", e " + fora.size() + " que já passaram por aqui.");
    if (primeira) topo += " Primeira varredura: marquei todos como conhecidos.";
    else if (novos > 0) topo += " Atenção: " + novos + (novos == 1 ? " aparelho que eu nunca tinha visto." : " aparelhos que eu nunca tinha visto.");
    topo += " Aparelhos dormindo podem não responder; a lista vai crescendo a cada varredura.";
    Proativo.notificar(c, 6700, "Varredura de rede", topo + sb, new Intent(c, MainActivity.class));
    return topo + sb + "\n\nPara dar nome: \"o aparelho 3 é a TV da sala\".";
  }

  private static String quando(long t) {
    long min = (System.currentTimeMillis() - t) / 60000;
    if (min < 60) return "há " + Math.max(1, min) + " min";
    if (min < 48 * 60) return "há " + (min / 60) + " h";
    return "em " + new java.text.SimpleDateFormat("dd/MM", BR).format(new java.util.Date(t));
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
    for (Network nw : cm.getAllNetworks()) {
      NetworkCapabilities cap = cm.getNetworkCapabilities(nw);
      if (cap != null && cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) rede = nw;
    }
    if (rede == null) return null;
    LinkProperties lp = cm.getLinkProperties(rede);
    if (lp == null) return null;
    byte[] meu = null;
    for (LinkAddress la : lp.getLinkAddresses()) if (la.getAddress() instanceof Inet4Address) meu = la.getAddress().getAddress();
    if (meu == null) return null;
    String gw = "";
    for (RouteInfo r : lp.getRoutes()) if (r.isDefaultRoute() && r.getGateway() instanceof Inet4Address) gw = r.getGateway().getHostAddress();
    final String meuIp = (meu[0] & 255) + "." + (meu[1] & 255) + "." + (meu[2] & 255) + "." + (meu[3] & 255);
    final String base = (meu[0] & 255) + "." + (meu[1] & 255) + "." + (meu[2] & 255) + ".";
    varrendo = true;
    Map<String, Aparelho> achados = new LinkedHashMap<>();
    WifiManager.MulticastLock trava = null;
    try {
      WifiManager wm = (WifiManager) c.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
      if (wm != null) {
        trava = wm.createMulticastLock("ultron-rede");
        trava.setReferenceCounted(false);
        trava.acquire();
      }
    } catch (Exception semTrava) {
      trava = null;
    }
    try {
      // rodada 1: os aparelhos se anunciam (e o "chamado" acorda a tabela de vizinhos do Wi-Fi)
      netbios(base, achados);
      ssdp(base, achados);
      mdns(base, achados);
      // rodada 2: portas comuns em todos os endereços de uma vez
      List<String> faltam = new ArrayList<>();
      for (int i = 1; i < 255; i++) if (!achados.containsKey(base + i)) faltam.add(base + i);
      bater(faltam, PORTAS_RAPIDAS, 450, achados, false);
      // rodada 3: quem não respondeu ganha uma segunda chance (muitos acordam com a primeira)
      faltam.clear();
      for (int i = 1; i < 255; i++) if (!achados.containsKey(base + i)) faltam.add(base + i);
      bater(faltam, new int[]{80, 443, 62078}, 700, achados, false);
      // quem apareceu: todas as portas, para adivinhar o que é
      bater(new ArrayList<>(achados.keySet()), PORTAS, 500, achados, true);
    } finally {
      if (trava != null) try {
        trava.release();
      } catch (Exception ignorado) {
      }
      varrendo = false;
    }
    novo(achados, meuIp);
    if (!gw.isEmpty()) novo(achados, gw);
    List<Aparelho> lista = new ArrayList<>(achados.values());
    // nome pelo DNS do roteador (muitos roteadores dão o nome do aparelho): poucos fios, com prazo
    ExecutorService nomes = Executors.newFixedThreadPool(6);
    for (Aparelho a : lista) {
      if (!a.nome.isEmpty()) continue;
      nomes.execute(() -> {
        try {
          String h = InetAddress.getByName(a.ip).getCanonicalHostName();
          if (h != null && !h.equals(a.ip)) a.host = h.replaceAll("\\.(lan|home|local|localdomain|router)$", "");
        } catch (Exception ignorado) {
        }
      });
    }
    nomes.shutdown();
    try {
      nomes.awaitTermination(5, TimeUnit.SECONDS);
    } catch (InterruptedException ignorado) {
    }
    nomes.shutdownNow();
    Map<String, String> arp = arp();
    for (Aparelho a : lista) {
      if (arp.containsKey(a.ip)) a.mac = arp.get(a.ip);
      a.tipo = a.ip.equals(meuIp) ? "este celular" : a.ip.equals(gw) ? "roteador" : adivinhar(a);
    }
    lista.sort((x, y) -> Integer.compare(ultimo(x.ip), ultimo(y.ip)));
    return lista;
  }

  private static Aparelho novo(Map<String, Aparelho> m, String ip) {
    Aparelho a = m.get(ip);
    if (a == null) {
      a = new Aparelho();
      a.ip = ip;
      m.put(ip, a);
    }
    return a;
  }

  private static int ultimo(String ip) {
    try {
      return Integer.parseInt(ip.substring(ip.lastIndexOf('.') + 1));
    } catch (Exception e) {
      return 0;
    }
  }

  /** Conexões sem bloqueio: centenas de endereços ao mesmo tempo num só fio. "Recusou" também prova que existe. */
  private static void bater(List<String> ips, int[] portas, int prazoMs, Map<String, Aparelho> achados, boolean anotarPortas) {
    final int LOTE = 240; // abaixo do limite de arquivos abertos do Android
    List<Object[]> alvos = new ArrayList<>();
    for (String ip : ips) for (int p : portas) alvos.add(new Object[]{ip, p});
    for (int ini = 0; ini < alvos.size(); ini += LOTE) {
      try (Selector sel = Selector.open()) {
        List<SocketChannel> abertos = new ArrayList<>();
        for (int i = ini; i < Math.min(alvos.size(), ini + LOTE); i++) {
          String ip = (String) alvos.get(i)[0];
          if (!anotarPortas && achados.containsKey(ip)) continue;
          try {
            SocketChannel ch = SocketChannel.open();
            ch.configureBlocking(false);
            abertos.add(ch);
            if (ch.connect(new InetSocketAddress(ip, (Integer) alvos.get(i)[1]))) {
              Aparelho a = novo(achados, ip);
              if (anotarPortas) a.portas.add((Integer) alvos.get(i)[1]);
            } else {
              ch.register(sel, SelectionKey.OP_CONNECT, alvos.get(i));
            }
          } catch (Exception ignorado) {
          }
        }
        long fim = System.currentTimeMillis() + prazoMs;
        while (System.currentTimeMillis() < fim && !sel.keys().isEmpty()) {
          if (sel.select(Math.max(1, fim - System.currentTimeMillis())) == 0) continue;
          Iterator<SelectionKey> it = sel.selectedKeys().iterator();
          while (it.hasNext()) {
            SelectionKey k = it.next();
            it.remove();
            Object[] alvo = (Object[]) k.attachment();
            SocketChannel ch = (SocketChannel) k.channel();
            try {
              ch.finishConnect();
              Aparelho a = novo(achados, (String) alvo[0]);
              if (anotarPortas) a.portas.add((Integer) alvo[1]);
            } catch (java.net.ConnectException e) {
              String msg = e.getMessage() == null ? "" : e.getMessage().toLowerCase(Locale.ROOT);
              if (msg.contains("refused")) novo(achados, (String) alvo[0]); // porta fechada, mas o aparelho existe
            } catch (Exception ignorado) {
            }
            k.cancel();
          }
        }
        for (SocketChannel ch : abertos) try {
          ch.close();
        } catch (Exception ignorado) {
        }
      } catch (Exception ignorado) {
      }
    }
  }

  /** NetBIOS: computadores Windows (e alguns outros) respondem com o próprio nome. */
  private static void netbios(String base, Map<String, Aparelho> achados) {
    byte[] q = {0x13, 0x37, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0x20, 0x43, 0x4b, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41,
        0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41,
        0x41, 0x41, 0, 0, 0x21, 0, 1};
    try (DatagramSocket s = new DatagramSocket()) {
      for (int i = 1; i < 255; i++) {
        try {
          s.send(new DatagramPacket(q, q.length, InetAddress.getByName(base + i), 137));
        } catch (Exception ignorado) {
        }
      }
      ouvir(s, 1200, (ip, dados, n) -> {
        Aparelho a = novo(achados, ip);
        if (n > 57 && a.nome.isEmpty()) { // primeiro nome da tabela de nomes
          String nome = new String(dados, 57, 15, StandardCharsets.US_ASCII).trim();
          if (nome.matches("[\\w .-]{1,15}")) a.nome = nome;
        }
        a.pista += " netbios";
      });
    } catch (Exception ignorado) {
    }
  }

  /** SSDP/UPnP: TVs, Chromecast, consoles, roteadores e caixas de som respondem dizendo o que são. */
  private static void ssdp(String base, Map<String, Aparelho> achados) {
    String msg = "M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 1\r\nST: ssdp:all\r\n\r\n";
    byte[] b = msg.getBytes(StandardCharsets.US_ASCII);
    try (DatagramSocket s = new DatagramSocket()) {
      InetAddress grupo = InetAddress.getByName("239.255.255.250");
      s.send(new DatagramPacket(b, b.length, grupo, 1900));
      s.send(new DatagramPacket(b, b.length, grupo, 1900));
      ouvir(s, 1800, (ip, dados, n) -> {
        if (!ip.startsWith(base)) return;
        Aparelho a = novo(achados, ip);
        String r = new String(dados, 0, n, StandardCharsets.US_ASCII).toLowerCase(Locale.ROOT);
        Matcher m = Pattern.compile("(?m)^server:\\s*(.+)$").matcher(r);
        if (m.find() && !a.pista.contains(m.group(1).trim())) a.pista += " " + m.group(1).trim();
        Matcher st = Pattern.compile("(?m)^st:\\s*(.+)$").matcher(r);
        if (st.find() && a.pista.length() < 300) a.pista += " " + st.group(1).trim();
      });
    } catch (Exception ignorado) {
    }
  }

  /** mDNS/Bonjour: iPhone, Mac, Chromecast, impressoras e muitos Androids respondem com nome ".local". */
  private static void mdns(String base, Map<String, Aparelho> achados) {
    String[] servicos = {"_services._dns-sd._udp.local", "_googlecast._tcp.local", "_companion-link._tcp.local",
        "_airplay._tcp.local", "_ipp._tcp.local", "_spotify-connect._tcp.local", "_device-info._tcp.local"};
    try (DatagramSocket s = new DatagramSocket()) {
      InetAddress grupo = InetAddress.getByName("224.0.0.251");
      for (String sv : servicos) {
        byte[] q = consulta(sv);
        s.send(new DatagramPacket(q, q.length, grupo, 5353));
      }
      ouvir(s, 1800, (ip, dados, n) -> {
        if (!ip.startsWith(base)) return;
        Aparelho a = novo(achados, ip);
        String r = new String(dados, 0, n, StandardCharsets.ISO_8859_1).toLowerCase(Locale.ROOT);
        for (String sv : servicos) if (r.contains(sv.substring(0, sv.indexOf('.')))) a.pista += " " + sv;
        Matcher m = Pattern.compile("([a-z0-9][a-z0-9 _'-]{1,40})\\x05local").matcher(r);
        while (m.find() && a.nome.isEmpty()) {
          String nome = m.group(1).trim();
          if (!nome.startsWith("_")) a.nome = nome;
        }
      });
    } catch (Exception ignorado) {
    }
  }

  private static byte[] consulta(String nome) {
    java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
    bo.write(0);
    bo.write(0);
    bo.write(0);
    bo.write(0);
    bo.write(0);
    bo.write(1);
    for (int i = 0; i < 6; i++) bo.write(0);
    for (String parte : nome.split("\\.")) {
      byte[] p = parte.getBytes(StandardCharsets.US_ASCII);
      bo.write(p.length);
      bo.write(p, 0, p.length);
    }
    bo.write(0);
    bo.write(0);
    bo.write(12); // PTR
    bo.write(0x80); // pede resposta direta (unicast) para este socket
    bo.write(1);
    return bo.toByteArray();
  }

  interface Resposta {
    void chegou(String ip, byte[] dados, int n);
  }

  private static void ouvir(DatagramSocket s, int ms, Resposta r) throws Exception {
    long fim = System.currentTimeMillis() + ms;
    byte[] buf = new byte[4096];
    while (System.currentTimeMillis() < fim) {
      s.setSoTimeout((int) Math.max(1, fim - System.currentTimeMillis()));
      DatagramPacket p = new DatagramPacket(buf, buf.length);
      try {
        s.receive(p);
      } catch (SocketTimeoutException acabou) {
        break;
      }
      try {
        r.chegou(p.getAddress().getHostAddress(), p.getData(), p.getLength());
      } catch (Exception ignorado) {
      }
    }
  }

  private static String adivinhar(Aparelho a) {
    String h = (a.host + " " + a.nome + " " + a.pista).toLowerCase(Locale.ROOT);
    List<Integer> p = a.portas;
    if (p.contains(9295) || h.contains("ps4") || h.contains("ps5") || h.contains("playstation")) return "PlayStation";
    if (h.contains("xbox")) return "Xbox";
    if (p.contains(62078) || h.contains("iphone") || h.contains("ipad") || h.contains("companion-link")) return "iPhone ou iPad";
    if (h.contains("googlecast") || h.contains("chromecast") || p.contains(8008) || p.contains(8009)) return "TV ou Chromecast";
    if (h.contains("tv") || h.contains("roku") || h.contains("webos") || h.contains("tizen") || h.contains("bravia")
        || h.contains("mediarenderer")) return "TV";
    if (h.contains("android") || h.contains("galaxy") || h.contains("redmi") || h.contains("xiaomi") || h.contains("poco")
        || h.contains("motorola") || h.contains("moto-") || p.contains(5555)) return "celular Android";
    if (h.contains("_ipp") || p.contains(9100) || h.contains("print") || h.contains("epson") || h.contains("deskjet")) return "impressora";
    if (p.contains(554) || h.contains("ipcam") || h.contains("camera") || h.contains("hikvision") || h.contains("intelbras")
        || h.contains("ipc")) return "câmera";
    if (h.contains("netbios") || p.contains(445) || p.contains(139) || h.contains("desktop") || h.contains("laptop")
        || h.contains("windows")) return "computador";
    if (p.contains(7000) || h.contains("airplay") || h.contains("macbook") || h.contains("imac")) return "aparelho Apple";
    if (h.contains("echo") || h.contains("alexa") || h.contains("google-home") || h.contains("nest")) return "assistente de voz";
    if (h.contains("spotify")) return "caixa de som";
    if (h.contains("esp") || h.contains("tuya") || h.contains("smart") || h.contains("lamp") || h.contains("sonoff")) return "aparelho inteligente";
    if (h.contains("internetgatewaydevice") || h.contains("wanipconnection")) return "roteador ou repetidor";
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
          if (!prefs(c).getBoolean("rede_vigia", false) || varrendo) return;
          List<Aparelho> lista = varrer(c);
          if (lista == null) return;
          JSONObject conhecidos = json(c, "rede_conhecidos");
          JSONObject info = json(c, "rede_info");
          boolean primeira = conhecidos.length() == 0;
          List<String> novos = new ArrayList<>();
          for (Aparelho a : lista) {
            if (!primeira && !conhecidos.has(a.chave())) novos.add(a.descricao() + " (" + a.ip + ")");
            conhecidos.put(a.chave(), System.currentTimeMillis());
            info.put(a.chave(), a.descricao() + " · " + a.ip);
          }
          prefs(c).edit().putString("rede_conhecidos", conhecidos.toString()).putString("rede_info", info.toString()).apply();
          if (novos.isEmpty()) return;
          String frase = (novos.size() == 1 ? "Entrou um aparelho novo no seu Wi-Fi: " : "Entraram aparelhos novos no seu Wi-Fi: ")
              + String.join(", ", novos) + ". Se não for de ninguém da casa, troque a senha do Wi-Fi.";
          Proativo.notificar(c, 6702, "Aparelho novo no Wi-Fi", frase, new Intent(c, MainActivity.class));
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
