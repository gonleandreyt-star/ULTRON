# Transforma o código do JARVIS no ULTRON (roda na receita, depois de copiar os arquivos).
# Troca pacote, nomes, tratamento e cores, e faz os ajustes que só o ULTRON tem.
import glob, re
trocas = [
    ("package com.jarvis.pessoal;", "package com.ultron.app;"),
    ("com.jarvis.pessoal.", "com.ultron.app."),
    ("jarvis[,", "(?:jarvis|ultron)[,"),
    ("J.A.R.V.I.S.", "U.L.T.R.O.N."), ("JARVIS", "ULTRON"), ("Jarvis", "Ultron"),
    ("senhor", "chefe"), ("Senhor", "Chefe"),
    ("#4FD8FF", "#FF3B30"), ("#1D9FD6", "#B3261E"), ("#BFF1FF", "#FFD0CC"), ("#030912", "#1E0303"),
    ("#0A1626", "#330707"), ("#1B3A57", "#8A1C1C"), ("#12324D", "#5C1010"), ("#0E2A44", "#4D0C0C"),
    ("#0B2238", "#520A0A"), ("#6F93AA", "#E07A72"), ("#E6F6FF", "#FFECEC"),
    ("79, 216, 255", "255, 59, 48"), ("10, 22, 38", "70, 10, 10"), ("29, 159, 214", "179, 38, 30"),
]
for arq in glob.glob("app/src/main/java/com/ultron/app/*.java"):
    s = open(arq, encoding="utf-8").read()
    for a, b in trocas:
        s = s.replace(a, b)
    if arq.endswith("AvisoService.java") and "Espera.chegou" not in s:
        # o ULTRON também anota os valores dos bancos para o controle de gastos
        s = s.replace('if (cat != null && importante) guardarResumo(this, cat, nomeApp, quem, texto);',
                      'if (cat != null && importante) guardarResumo(this, cat, nomeApp, quem, texto);\n'
                      '    if ("banco".equals(cat)) Financas.registrar(this, nomeApp, quem, texto);')
        # o ULTRON espera mensagens de alguém ("me avisa quando a Maria responder") e vibra no silencioso
        s = s.replace('  static String comando(Context c, String fala) {\n',
                      '  static String comando(Context c, String fala) {\n'
                      '    String espera = Espera.comando(c, fala);\n'
                      '    if (espera != null) return espera;\n')
        s = s.replace('    // fica quieto no silencioso, no vibrar e durante ligações\n',
                      '    AudioManager som = (AudioManager) getSystemService(AUDIO_SERVICE);\n'
                      '    boolean quieto = som != null && (som.getRingerMode() != AudioManager.RINGER_MODE_NORMAL\n'
                      '        || som.getMode() != AudioManager.MODE_NORMAL);\n'
                      '    String esperada = Espera.chegou(this, sbn, nomeApp, quem, onde, texto, acao != null, vigiado, quieto);\n'
                      '    if (esperada != null) {\n'
                      '      if (pronto && !quieto) tts.speak(esperada, TextToSpeech.QUEUE_ADD, null, acao != null ? "resp|" + quem : sbn.getKey());\n'
                      '      return;\n'
                      '    }\n'
                      '    // fica quieto no silencioso, no vibrar e durante ligações\n')
    if arq.endswith("Escuta.java"):
        s = re.sub(r'private static final String GRAMATICA =.*?;',
                   'private static final String GRAMATICA = "[\\"ultron\\", \\"ultra\\", \\"ultras\\", \\"ultrom\\", \\"oi ultra\\", \\"[unk]\\"]";',
                   s, flags=re.S)
        s = re.sub(r'private static final String\[\] PALAVRAS = \{.*?\};',
                   'private static final String[] PALAVRAS = {"ultron", "ultra", "ultras", "ultrom"};',
                   s, flags=re.S)
    open(arq, "w", encoding="utf-8").write(s)
print("ULTRON pronto:", sorted(glob.glob("app/src/main/java/com/ultron/app/*.java")))

# ---------- controle total do celular (Controle, Ajustes, Notificacoes) ----------
import os
manifesto = "app/src/main/AndroidManifest.xml"
m = open(manifesto, encoding="utf-8").read()
for perm in ["android.permission.WRITE_SETTINGS", "android.permission.ACCESS_NOTIFICATION_POLICY",
             "android.permission.MANAGE_EXTERNAL_STORAGE", "android.permission.READ_EXTERNAL_STORAGE",
             "android.permission.VIBRATE", "android.permission.RECEIVE_BOOT_COMPLETED",
             "android.permission.USE_EXACT_ALARM", "android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS"]:
    if perm not in m:
        m = m.replace("<queries>", '<uses-permission android:name="%s" />\n    <queries>' % perm, 1)
if ".Controle" not in m:
    m = m.replace("</application>", """    <service
            android:name=".Controle"
            android:exported="false"
            android:label="ULTRON - controle de apps"
            android:permission="android.permission.BIND_ACCESSIBILITY_SERVICE">
            <intent-filter>
                <action android:name="android.accessibilityservice.AccessibilityService" />
            </intent-filter>
            <meta-data android:name="android.accessibilityservice" android:resource="@xml/controle" />
        </service>
    </application>""", 1)
# ---------- ULTRON proativo (resumos e alertas sozinho) e olhos (câmera) ----------
if "SCHEDULE_EXACT_ALARM" not in m:
    m = m.replace("<queries>", '<uses-permission android:name="android.permission.SCHEDULE_EXACT_ALARM" android:maxSdkVersion="32" />\n    <queries>', 1)
if "android.speech.RecognitionService" not in m:
    # ouvir sem janela: precisa enxergar o serviço de voz do Google; e a câmera para os olhos
    m = m.replace("<queries>", """<queries>
        <intent><action android:name="android.speech.RecognitionService" /></intent>
        <intent><action android:name="android.media.action.IMAGE_CAPTURE" /></intent>""", 1)
if ".Proativo" not in m:
    m = m.replace("</application>", """    <receiver
            android:name=".Proativo"
            android:exported="true">
            <intent-filter>
                <action android:name="android.intent.action.BOOT_COMPLETED" />
                <action android:name="android.intent.action.MY_PACKAGE_REPLACED" />
            </intent-filter>
        </receiver>
    </application>""", 1)
if ".Mente" not in m:
    # mente própria: o Android chama o ULTRON de tempos em tempos para pensar sozinho
    m = m.replace("</application>", """    <service
            android:name=".Mente"
            android:exported="false"
            android:permission="android.permission.BIND_JOB_SERVICE" />
    </application>""", 1)
open(manifesto, "w", encoding="utf-8").write(m)
print("ULTRON proativo, olhos e mente própria registrados no manifesto")
os.makedirs("app/src/main/res/xml", exist_ok=True)
os.makedirs("app/src/main/res/values", exist_ok=True)
open("app/src/main/res/xml/controle.xml", "w", encoding="utf-8").write("""<?xml version="1.0" encoding="utf-8"?>
<accessibility-service xmlns:android="http://schemas.android.com/apk/res/android"
    android:accessibilityEventTypes="typeWindowStateChanged|typeWindowContentChanged|typeWindowsChanged"
    android:accessibilityFeedbackType="feedbackGeneric"
    android:accessibilityFlags="flagDefault|flagIncludeNotImportantViews|flagReportViewIds|flagRetrieveInteractiveWindows"
    android:canRetrieveWindowContent="true"
    android:canPerformGestures="true"
    android:canTakeScreenshot="true"
    android:notificationTimeout="100"
    android:description="@string/controle_descricao" />
""")
open("app/src/main/res/values/textos_controle.xml", "w", encoding="utf-8").write("""<?xml version="1.0" encoding="utf-8"?>
<resources>
    <string name="controle_descricao">Deixa o ULTRON ver a tela e tocar, digitar, rolar e mudar configurações quando você pedir por voz.</string>
</resources>
""")

# o AvisoService avisa quando está ligado, para o ULTRON listar, abrir, responder e limpar notificações
aviso = "app/src/main/java/com/ultron/app/AvisoService.java"
if os.path.exists(aviso):
    a = open(aviso, encoding="utf-8").read()
    if "static volatile AvisoService ativo" not in a:
        a = a.replace("implements TextToSpeech.OnInitListener {\n",
                      "implements TextToSpeech.OnInitListener {\n  static volatile AvisoService ativo; // usado pelo Notificacoes\n", 1)
        a = a.replace("  public void onListenerConnected() {\n", "  public void onListenerConnected() {\n    ativo = this;\n", 1)
        a = a.replace("  private void desligar() {\n", "  private void desligar() {\n    ativo = null;\n", 1)
    if "Audios.notar" not in a:
        # anota quem mandou áudio e quando, para o ULTRON saber de quem é cada mensagem de voz
        a = a.replace("    String texto = x.toString().trim();\n",
                      "    String texto = x.toString().trim();\n    Audios.notar(this, pacote, quem, texto, sbn.getPostTime());\n", 1)
    open(aviso, "w", encoding="utf-8").write(a)
    print("AvisoService ligado ao Notificacoes e ao Audios:", a.count("ativo"), a.count("Audios.notar"))
print("Controle total do celular registrado no manifesto")

# ---------- evolução avançada: antigolpe, voz do dono, autoconserto e demonstração ----------
if os.path.exists(aviso):
    a = open(aviso, encoding="utf-8").read()
    if "RespostaAuto.chegou" not in a:
        # respostas automáticas no jeito do chefe
        a = a.replace("      if (acao != null) guardar(quem, acao);\n",
                      "      if (acao != null) guardar(quem, acao);\n"
                      "      RespostaAuto.chegou(this, sbn, pacote, quem, texto, acao);\n", 1)
        open(aviso, "w", encoding="utf-8").write(a)
    print("Respostas automáticas ligadas ao AvisoService:", a.count("RespostaAuto.chegou"))
    if "Sentinela.analisar" not in a:
        # toda mensagem que chega passa pela sentinela antigolpe
        a = a.replace("    Audios.notar(this, pacote, quem, texto, sbn.getPostTime());\n",
                      "    Audios.notar(this, pacote, quem, texto, sbn.getPostTime());\n"
                      "    Sentinela.analisar(this, pacote, quem, texto);\n", 1)
        open(aviso, "w", encoding="utf-8").write(a)
    print("Sentinela antigolpe ligada:", a.count("Sentinela.analisar"))

escuta = "app/src/main/java/com/ultron/app/Escuta.java"
if os.path.exists(escuta):
    e = open(escuta, encoding="utf-8").read()
    if "VozDono" not in e:
        # só acorda com a voz do dono (impressão de voz do Vosk)
        e = e.replace("new Recognizer(modelo, 16000.0f, GRAMATICA)", "VozDono.reconhecedor(this, modelo, GRAMATICA)", 1)
        e = e.replace("""      if (t.contains(p)) {
        acordar();
        return;
      }""", """      if (t.contains(p)) {
        if (VozDono.permite(this, json)) acordar();
        return;
      }""", 1)
        open(escuta, "w", encoding="utf-8").write(e)
    print("Voz do dono no modo escuta:", e.count("VozDono"))

m = open(manifesto, encoding="utf-8").read()
if ".UltronApp" not in m:
    # caixa-preta do autoconserto: começa antes de tudo
    m = m.replace('android:label="ULTRON"', 'android:name=".UltronApp"\n        android:label="ULTRON"', 1)
if "android.intent.category.HOME" not in m.split("<application")[0]:
    # a demonstração precisa saber qual é a tela inicial para não gravar os toques nela
    m = m.replace("<queries>", """<queries>
        <intent><action android:name="android.intent.action.MAIN" /><category android:name="android.intent.category.HOME" /></intent>""", 1)
open(manifesto, "w", encoding="utf-8").write(m)
print("Autoconserto e demonstração no manifesto:", m.count(".UltronApp"))

# modelo de impressão de voz (Vosk speaker model): fica em assets/modelo-spk
spk = "app/src/main/assets/modelo-spk"
if not os.path.exists(os.path.join(spk, "mfcc.conf")):
    try:
        import urllib.request, zipfile, io, shutil
        dados = urllib.request.urlopen("https://alphacephei.com/vosk/models/vosk-model-spk-0.4.zip", timeout=120).read()
        zipfile.ZipFile(io.BytesIO(dados)).extractall("spk_tmp")
        os.makedirs("app/src/main/assets", exist_ok=True)
        shutil.rmtree(spk, ignore_errors=True)
        shutil.move("spk_tmp/vosk-model-spk-0.4", spk)
        print("Modelo de voz do dono baixado:", os.listdir(spk))
    except Exception as erro:
        print("::warning::Não baixei o modelo de voz do dono (a trava de voz fica desligada):", erro)

# ---------- o porteiro: filtro de ligações ----------
m = open(manifesto, encoding="utf-8").read()
for perm in ["android.permission.READ_PHONE_STATE", "android.permission.READ_CALL_LOG", "android.permission.SEND_SMS"]:
    if perm not in m:
        m = m.replace("<queries>", '<uses-permission android:name="%s" />\n    <queries>' % perm, 1)
if ".Porteiro" not in m:
    m = m.replace("</application>", """    <service
            android:name=".Porteiro"
            android:exported="true"
            android:permission="android.permission.BIND_SCREENING_SERVICE">
            <intent-filter>
                <action android:name="android.telecom.CallScreeningService" />
            </intent-filter>
        </service>
        <receiver
            android:name=".Porteiro$Chamada"
            android:exported="true">
            <intent-filter>
                <action android:name="android.intent.action.PHONE_STATE" />
            </intent-filter>
        </receiver>
    </application>""", 1)
open(manifesto, "w", encoding="utf-8").write(m)
print("Porteiro registrado no manifesto:", m.count(".Porteiro"))

# ---------- agenda: avisos dos compromissos ----------
m = open(manifesto, encoding="utf-8").read()
if ".Agenda$Alarme" not in m:
    m = m.replace("</application>", """    <receiver
            android:name=".Agenda$Alarme"
            android:exported="false" />
    </application>""", 1)
open(manifesto, "w", encoding="utf-8").write(m)
print("Agenda registrada no manifesto:", m.count(".Agenda$Alarme"))

# ---------- modo fantasma e modo missão ----------
m = open(manifesto, encoding="utf-8").read()
for nome in [".Fantasma$Fim", ".Missao$Cobranca"]:
    if nome not in m:
        m = m.replace("</application>", """    <receiver
            android:name="%s"
            android:exported="false" />
    </application>""" % nome, 1)
open(manifesto, "w", encoding="utf-8").write(m)
print("Fantasma e missão no manifesto:", m.count(".Fantasma$Fim"), m.count(".Missao$Cobranca"))

# ---------- ícone novo: miniatura do holograma da tela (opção A) ----------
os.makedirs("app/src/main/res/drawable", exist_ok=True)
os.makedirs("app/src/main/res/mipmap-anydpi-v26", exist_ok=True)
open("app/src/main/res/drawable/ic_reator.xml", "w", encoding="utf-8").write("""<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android" xmlns:aapt="http://schemas.android.com/aapt" android:width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108">
<group android:translateX="54" android:translateY="54" android:scaleX="0.74" android:scaleY="0.74">
<path android:pathData="M-46.00,0.00 a46,46 0 1,0 92,0 a46,46 0 1,0 -92,0"><aapt:attr name="android:fillColor"><gradient android:type="radial" android:centerX="0" android:centerY="0" android:gradientRadius="46" android:startColor="#8CFF3B30" android:endColor="#00FF3B30"/></aapt:attr></path>
<group android:rotation="-18"><path android:pathData="M-44,0 a44,17 0 1,0 88,0 a44,17 0 1,0 -88,0" android:strokeColor="#FF3B30" android:strokeWidth="2.4" android:fillColor="#00000000"/></group>
<group android:rotation="48"><path android:pathData="M-40,0 a40,26 0 1,0 80,0 a40,26 0 1,0 -80,0" android:strokeColor="#B3261E" android:strokeWidth="1.5" android:fillColor="#00000000"/></group>
<group android:rotation="100"><path android:pathData="M-36,0 a36,12 0 1,0 72,0 a36,12 0 1,0 -72,0" android:strokeColor="#CCFF3B30" android:strokeWidth="1.5" android:fillColor="#00000000"/></group>
<path android:pathData="M40.00,0.00 L41.60,0.00 M39.68,5.01 L41.27,5.21 M38.74,9.95 L40.29,10.35 M37.19,14.72 L38.68,15.31 M35.05,19.27 L36.45,20.04 M32.36,23.51 L33.66,24.45 M29.16,27.38 L30.33,28.48 M25.50,30.82 L26.52,32.05 M21.43,33.77 L22.29,35.12 M17.03,36.19 L17.71,37.64 M12.36,38.04 L12.86,39.56 M7.50,39.29 L7.80,40.86 M2.51,39.92 L2.61,41.52 M-2.51,39.92 L-2.61,41.52 M-7.50,39.29 L-7.80,40.86 M-12.36,38.04 L-12.86,39.56 M-17.03,36.19 L-17.71,37.64 M-21.43,33.77 L-22.29,35.12 M-25.50,30.82 L-26.52,32.05 M-29.16,27.38 L-30.33,28.48 M-32.36,23.51 L-33.66,24.45 M-35.05,19.27 L-36.45,20.04 M-37.19,14.72 L-38.68,15.31 M-38.74,9.95 L-40.29,10.35 M-39.68,5.01 L-41.27,5.21 M-40.00,0.00 L-41.60,0.00 M-39.68,-5.01 L-41.27,-5.21 M-38.74,-9.95 L-40.29,-10.35 M-37.19,-14.72 L-38.68,-15.31 M-35.05,-19.27 L-36.45,-20.04 M-32.36,-23.51 L-33.66,-24.45 M-29.16,-27.38 L-30.33,-28.48 M-25.50,-30.82 L-26.52,-32.05 M-21.43,-33.77 L-22.29,-35.12 M-17.03,-36.19 L-17.71,-37.64 M-12.36,-38.04 L-12.86,-39.56 M-7.50,-39.29 L-7.80,-40.86 M-2.51,-39.92 L-2.61,-41.52 M2.51,-39.92 L2.61,-41.52 M7.50,-39.29 L7.80,-40.86 M12.36,-38.04 L12.86,-39.56 M17.03,-36.19 L17.71,-37.64 M21.43,-33.77 L22.29,-35.12 M25.50,-30.82 L26.52,-32.05 M29.16,-27.38 L30.33,-28.48 M32.36,-23.51 L33.66,-24.45 M35.05,-19.27 L36.45,-20.04 M37.19,-14.72 L38.68,-15.31 M38.74,-9.95 L40.29,-10.35 M39.68,-5.01 L41.27,-5.21" android:strokeColor="#B3FFD0CC" android:strokeWidth="1.6" android:strokeLineCap="round"/>
<path android:pathData="M-22,-8 A24,24 0 0,1 6,-23" android:strokeColor="#FFD0CC" android:strokeWidth="1.4" android:fillColor="#00000000"/>
<path android:pathData="M18,14 A24,24 0 0,1 -10,22" android:strokeColor="#FF8A7F" android:strokeWidth="1.4" android:fillColor="#00000000"/>
<path android:pathData="M-26,10 A28,28 0 0,1 -18,-20" android:strokeColor="#FF3B30" android:strokeWidth="1.2" android:fillColor="#00000000"/>
<path android:pathData="M-9,-3 A9.5,9.5 0 1,1 -3,9" android:strokeColor="#FF3B30" android:strokeWidth="2.2" android:fillColor="#00000000"/>
<path android:pathData="M8,-9 A13,13 0 0,1 10,9" android:strokeColor="#FFD0CC" android:strokeWidth="1.3" android:fillColor="#00000000"/>
<path android:fillColor="#CCFF3B30" android:pathData="M-30,-14 h4 v1.4 h-4 z M22,-18 h5 v1.4 h-5 z M10,26 h4 v1.4 h-4 z M-14,18 h1.4 v4 h-1.4 z M28,6 h1.4 v4 h-1.4 z M-6,-30 h4 v1.4 h-4 z"/>
<path android:pathData="M-9.00,0.00 a9,9 0 1,0 18,0 a9,9 0 1,0 -18,0"><aapt:attr name="android:fillColor"><gradient android:type="radial" android:centerX="0" android:centerY="0" android:gradientRadius="9" android:startColor="#FFFFFFFF" android:centerColor="#FFFF3B30" android:endColor="#00FF3B30"/></aapt:attr></path>
<path android:fillColor="#FFFFFFFF" android:pathData="M-3.50,0.00 a3.5,3.5 0 1,0 7.0,0 a3.5,3.5 0 1,0 -7.0,0"/>
</group></vector>
""")
open("app/src/main/res/drawable/ic_fundo.xml", "w", encoding="utf-8").write("""<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android" xmlns:aapt="http://schemas.android.com/aapt" android:width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108"><path android:pathData="M0,0 h108 v108 h-108 z"><aapt:attr name="android:fillColor"><gradient android:type="radial" android:centerX="54" android:centerY="50" android:gradientRadius="67" android:startColor="#FF2B0606" android:centerColor="#FF120202" android:endColor="#FF070101"/></aapt:attr></path></vector>
""")
open("app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml", "w", encoding="utf-8").write("""<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@drawable/ic_fundo" />
    <foreground android:drawable="@drawable/ic_reator" />
</adaptive-icon>
""")
print("Ícone novo do ULTRON (holograma) gravado")

# ---------- detector de esquecimento e pergunta do dia ----------
m = open(manifesto, encoding="utf-8").read()
for perm in ["android.permission.ACCESS_WIFI_STATE", "android.permission.ACCESS_NETWORK_STATE",
             "android.permission.BLUETOOTH_CONNECT"]:
    if '"%s"' % perm not in m:
        m = m.replace("<queries>", '<uses-permission android:name="%s" />\n    <queries>' % perm, 1)
if '"android.permission.BLUETOOTH"' not in m:
    m = m.replace("<queries>", '<uses-permission android:name="android.permission.BLUETOOTH" android:maxSdkVersion="30" />\n    <queries>', 1)
if ".Lembrador$Bt" not in m:
    m = m.replace("</application>", """    <receiver
            android:name=".Lembrador$Bt"
            android:exported="true">
            <intent-filter>
                <action android:name="android.bluetooth.device.action.ACL_CONNECTED" />
                <action android:name="android.bluetooth.device.action.ACL_DISCONNECTED" />
            </intent-filter>
        </receiver>
    </application>""", 1)
if ".Pergunta$Hora" not in m:
    m = m.replace("</application>", """    <receiver
            android:name=".Pergunta$Hora"
            android:exported="false" />
    </application>""", 1)
open(manifesto, "w", encoding="utf-8").write(m)
print("Esquecimento e pergunta no manifesto:", m.count(".Lembrador$Bt"), m.count(".Pergunta$Hora"))

# ---------- voz própria do ULTRON (offline: sherpa-onnx + voz "Cadu" + filtro do FiltroVoz) ----------
import io, zipfile, tarfile, shutil, urllib.request
SHERPA = "1.12.23"
pasta_java = "app/src/main/java/com/k2fsa/sherpa/onnx"
os.makedirs(pasta_java, exist_ok=True)
PONTE = {'OfflineTts.java': 'package com.k2fsa.sherpa.onnx;\n\n// Ponte mínima para o motor de voz offline (bibliotecas nativas do sherpa-onnx 1.12.23).\npublic class OfflineTts {\n  static {\n    System.loadLibrary("sherpa-onnx-jni");\n  }\n\n  private long ptr;\n\n  /** Com AssetManager (Android): caminhos relativos à pasta assets. Passe null para ler arquivos do disco. */\n  public OfflineTts(Object assetManager, OfflineTtsConfig config) {\n    ptr = assetManager != null ? newFromAsset(assetManager, config) : newFromFile(config);\n    if (ptr == 0) throw new IllegalStateException("motor de voz não carregou");\n  }\n\n  public int sampleRate() {\n    return getSampleRate(ptr);\n  }\n\n  /** Devolve as amostras (float -1..1) da fala. */\n  public float[] generate(String text, int sid, float speed) {\n    Object[] r = generateImpl(ptr, text, sid, speed);\n    return (float[]) r[0];\n  }\n\n  public void release() {\n    if (ptr != 0) delete(ptr);\n    ptr = 0;\n  }\n\n  private native long newFromAsset(Object assetManager, OfflineTtsConfig config);\n\n  private native long newFromFile(OfflineTtsConfig config);\n\n  private native void delete(long ptr);\n\n  private native int getSampleRate(long ptr);\n\n  private native Object[] generateImpl(long ptr, String text, int sid, float speed);\n}\n', 'OfflineTtsConfig.java': 'package com.k2fsa.sherpa.onnx;\n\npublic class OfflineTtsConfig {\n  public OfflineTtsModelConfig model = new OfflineTtsModelConfig();\n  public String ruleFsts = "";\n  public String ruleFars = "";\n  public int maxNumSentences = 1;\n  public float silenceScale = 0.2f;\n}\n', 'OfflineTtsKittenModelConfig.java': 'package com.k2fsa.sherpa.onnx;\n\npublic class OfflineTtsKittenModelConfig {\n  public String model = "";\n  public String voices = "";\n  public String tokens = "";\n  public String dataDir = "";\n  public float lengthScale = 1.0f;\n}\n', 'OfflineTtsKokoroModelConfig.java': 'package com.k2fsa.sherpa.onnx;\n\npublic class OfflineTtsKokoroModelConfig {\n  public String model = "";\n  public String voices = "";\n  public String tokens = "";\n  public String dataDir = "";\n  public String lexicon = "";\n  public String lang = "";\n  public String dictDir = "";\n  public float lengthScale = 1.0f;\n}\n', 'OfflineTtsMatchaModelConfig.java': 'package com.k2fsa.sherpa.onnx;\n\npublic class OfflineTtsMatchaModelConfig {\n  public String acousticModel = "";\n  public String vocoder = "";\n  public String lexicon = "";\n  public String tokens = "";\n  public String dataDir = "";\n  public String dictDir = "";\n  public float noiseScale = 1.0f;\n  public float lengthScale = 1.0f;\n}\n', 'OfflineTtsModelConfig.java': 'package com.k2fsa.sherpa.onnx;\n\npublic class OfflineTtsModelConfig {\n  public OfflineTtsVitsModelConfig vits = new OfflineTtsVitsModelConfig();\n  public OfflineTtsMatchaModelConfig matcha = new OfflineTtsMatchaModelConfig();\n  public OfflineTtsKokoroModelConfig kokoro = new OfflineTtsKokoroModelConfig();\n  public OfflineTtsKittenModelConfig kitten = new OfflineTtsKittenModelConfig();\n  public int numThreads = 1;\n  public boolean debug = false;\n  public String provider = "cpu";\n}\n', 'OfflineTtsVitsModelConfig.java': 'package com.k2fsa.sherpa.onnx;\n\n// Campos lidos pelo motor nativo (sherpa-onnx 1.12.23) pelo nome: não renomear.\npublic class OfflineTtsVitsModelConfig {\n  public String model = "";\n  public String lexicon = "";\n  public String tokens = "";\n  public String dataDir = "";\n  public String dictDir = "";\n  public float noiseScale = 0.667f;\n  public float noiseScaleW = 0.8f;\n  public float lengthScale = 1.0f;\n}\n'}
for nome, codigo in PONTE.items():
    open(os.path.join(pasta_java, nome), "w", encoding="utf-8").write(codigo)

def baixar(url, tentativas=3):
    for i in range(tentativas):
        try:
            return urllib.request.urlopen(url, timeout=300).read()
        except Exception as e:
            erro = e
    raise erro

try:
    # bibliotecas nativas do motor (só celulares ARM)
    for abi in ["arm64-v8a", "armeabi-v7a"]:
        os.makedirs("app/src/main/jniLibs/" + abi, exist_ok=True)
    aar = zipfile.ZipFile(io.BytesIO(baixar(
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/v%s/sherpa-onnx-%s.aar" % (SHERPA, SHERPA))))
    for n in aar.namelist():
        partes = n.split("/")
        if len(partes) == 3 and partes[0] == "jni" and partes[1] in ("arm64-v8a", "armeabi-v7a") \
                and partes[2] in ("libsherpa-onnx-jni.so", "libonnxruntime.so"):
            open("app/src/main/jniLibs/%s/%s" % (partes[1], partes[2]), "wb").write(aar.read(n))
    # a voz: modelo + tokens + dados de pronúncia (só o português, para o app não engordar)
    destino = "app/src/main/assets/voz-propria"
    shutil.rmtree(destino, ignore_errors=True)
    os.makedirs(destino + "/espeak-ng-data", exist_ok=True)
    tar = tarfile.open(fileobj=io.BytesIO(baixar(
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-pt_BR-cadu-medium.tar.bz2")), mode="r:bz2")
    for m in tar.getmembers():
        if not m.isfile():
            continue
        rel = m.name.split("/", 1)[1] if "/" in m.name else m.name
        if rel.endswith(".onnx"):
            alvo = destino + "/modelo.onnx"
        elif rel == "tokens.txt":
            alvo = destino + "/tokens.txt"
        elif rel.startswith("espeak-ng-data/"):
            nome = rel.split("/")[-1]
            if nome.endswith("_dict") and nome != "pt_dict":
                continue
            alvo = destino + "/" + rel
        else:
            continue
        if ".." in alvo:
            continue
        os.makedirs(os.path.dirname(alvo), exist_ok=True)
        open(alvo, "wb").write(tar.extractfile(m).read())
    print("Voz própria pronta:", os.path.getsize(destino + "/modelo.onnx") // 1048576, "MB")
except Exception as e:
    # sem a voz o app funciona igual (usa ElevenLabs ou Google): só avisa
    shutil.rmtree("app/src/main/assets/voz-propria", ignore_errors=True)
    for abi in ["arm64-v8a", "armeabi-v7a"]:
        for lib in ["libsherpa-onnx-jni.so", "libonnxruntime.so"]:
            try:
                os.remove("app/src/main/jniLibs/%s/%s" % (abi, lib))
            except OSError:
                pass
    print("::warning::Não baixei a voz própria (o ULTRON usa a voz reserva):", e)

# o modelo vai sem compressão (carrega rápido) e as bibliotecas comprimidas (APK menor)
g = open("app/build.gradle", encoding="utf-8").read()
if "noCompress 'onnx'" not in g:
    g = g.replace("    compileOptions {", """    androidResources { noCompress 'onnx' }
    packaging { jniLibs { useLegacyPackaging true } }
    compileOptions {""", 1)
    open("app/build.gradle", "w", encoding="utf-8").write(g)
print("Gradle com voz própria:", "noCompress 'onnx'" in g)

# ---------- alertas do ambiente e antecipação da rotina ----------
m = open(manifesto, encoding="utf-8").read()
for nome in [".Ambiente$Checar", ".Rotina$Aviso"]:
    if nome not in m:
        m = m.replace("</application>", """    <receiver
            android:name="%s"
            android:exported="false" />
    </application>""" % nome, 1)
open(manifesto, "w", encoding="utf-8").write(m)
print("Ambiente e rotina no manifesto:", m.count(".Ambiente$Checar"), m.count(".Rotina$Aviso"))

# ---------- chamado que não abre: notificação de reserva e volta a ouvir mais rápido ----------
escuta = "app/src/main/java/com/ultron/app/Escuta.java"
if os.path.exists(escuta):
    e = open(escuta, encoding="utf-8").read()
    if "Chamado.ouviuONome" not in e:
        e = e.replace("""    pausada = true;
    parar();""", """    pausada = true;
    parar();
    Chamado.ouviuONome(this);""", 1)
        e = e.replace("    }, 30000);", "    }, 12000);", 1)
        open(escuta, "w", encoding="utf-8").write(e)
    print("Chamado no modo escuta:", e.count("Chamado.ouviuONome"), e.count("12000"))

# ---------- bloqueio por voz, tempo de tela e modo sono ----------
m = open(manifesto, encoding="utf-8").read()
if "PACKAGE_USAGE_STATS" not in m:
    m = m.replace("<queries>", '<uses-permission android:name="android.permission.PACKAGE_USAGE_STATS" />\n    <queries>', 1)
if "android.intent.category.LAUNCHER" not in m.split("<application")[0]:
    m = m.replace("<queries>", """<queries>
        <intent><action android:name="android.intent.action.MAIN" /><category android:name="android.intent.category.LAUNCHER" /></intent>""", 1)
if ".Sono$Checar" not in m:
    m = m.replace("</application>", """    <receiver
            android:name=".Sono$Checar"
            android:exported="false" />
    </application>""", 1)
open(manifesto, "w", encoding="utf-8").write(m)
print("Bloqueio e sono no manifesto:", m.count("PACKAGE_USAGE_STATS"), m.count(".Sono$Checar"))

# ---------- capacete: HUD ao vivo pela câmera ----------
m = open(manifesto, encoding="utf-8").read()
if ".Capacete" not in m:
    m = m.replace("</application>", """    <activity
            android:name=".Capacete"
            android:exported="false"
            android:screenOrientation="portrait"
            android:theme="@android:style/Theme.Black.NoTitleBar.Fullscreen" />
    </application>""", 1)
open(manifesto, "w", encoding="utf-8").write(m)
print("Capacete no manifesto:", m.count(".Capacete"))

# ---------- ouvidos de sentinela: o modo escuta passa o áudio também para o classificador de sons (YAMNet) ----------
escuta = "app/src/main/java/com/ultron/app/Escuta.java"
if os.path.exists(escuta):
    e = open(escuta, encoding="utf-8").read()
    e = e.replace("private SpeechService escuta;", "private OuvidoDuplo escuta;", 1)
    e = e.replace("new SpeechService(VozDono.reconhecedor(this, modelo, GRAMATICA), 16000.0f)",
                  "new OuvidoDuplo(VozDono.reconhecedor(this, modelo, GRAMATICA), 16000.0f, this)", 1)
    open(escuta, "w", encoding="utf-8").write(e)
    print("Ouvido duplo no modo escuta:", e.count("new OuvidoDuplo("))
g = open("app/build.gradle", encoding="utf-8").read()
if False and "tasks-audio" not in g:  # classificador de sons: desligado até confirmar a montagem
    g = g.replace("implementation 'com.alphacephei:vosk-android:0.3.47@aar'",
                  "implementation 'com.alphacephei:vosk-android:0.3.47@aar'\n        implementation 'com.google.mediapipe:tasks-audio:0.10.14'", 1)
if "noCompress 'onnx'" in g and "'tflite'" not in g:
    g = g.replace("noCompress 'onnx'", "noCompress 'onnx', 'tflite'", 1)
open("app/build.gradle", "w", encoding="utf-8").write(g)
print("Classificador de sons no gradle:", g.count("tasks-audio"), g.count("'tflite'"))
try:
    os.makedirs("app/src/main/assets", exist_ok=True)
    if False and not os.path.exists("app/src/main/assets/yamnet.tflite"):
        dados = baixar("https://storage.googleapis.com/mediapipe-models/audio_classifier/yamnet/float32/1/yamnet.tflite")
        open("app/src/main/assets/yamnet.tflite", "wb").write(dados)
    print("Modelo de sons: desligado nesta versão")
except Exception as e:
    print("::warning::Não baixei o modelo de sons (os ouvidos de sentinela ficam desligados):", e)

# ---------- leitor de notificações: se o Android derrubar, pede para religar na hora ----------
aviso = "app/src/main/java/com/ultron/app/AvisoService.java"
if os.path.exists(aviso):
    a = open(aviso, encoding="utf-8").read()
    if "requestRebind" not in a:
        a = a.replace("""  public void onListenerDisconnected() {
    desligar();""", """  public void onListenerDisconnected() {
    desligar();
    try {
      requestRebind(new android.content.ComponentName(this, AvisoService.class));
    } catch (Exception ignorado) {
      // sem permissão
    }""", 1)
        open(aviso, "w", encoding="utf-8").write(a)
    print("Leitor de notificações religa sozinho:", a.count("requestRebind"))

# ---------- chamado discreto (bolha), rastreio de encomendas e Wi-Fi para visita ----------
escuta = "app/src/main/java/com/ultron/app/Escuta.java"
if os.path.exists(escuta):
    e = open(escuta, encoding="utf-8").read()
    if "Bolha.iniciar" not in e:
        e = e.replace("""    try {
      Intent i = new Intent(this, MainActivity.class);
      i.setAction(ACORDAR);""", """    if (!Bolha.iniciar(this)) try { // chamado discreto: só a bolhinha, sem abrir o app
      Intent i = new Intent(this, MainActivity.class);
      i.setAction(ACORDAR);""", 1)
        open(escuta, "w", encoding="utf-8").write(e)
    print("Bolha no modo escuta:", e.count("Bolha.iniciar"))
aviso = "app/src/main/java/com/ultron/app/AvisoService.java"
if os.path.exists(aviso):
    a = open(aviso, encoding="utf-8").read()
    if "Rastreio.notar" not in a:
        a = a.replace("    Sentinela.analisar(this, pacote, quem, texto);",
                      "    Sentinela.analisar(this, pacote, quem, texto);\n    Rastreio.notar(this, pacote, quem, texto); // códigos de rastreio", 1)
        open(aviso, "w", encoding="utf-8").write(a)
    print("Rastreio nas notificações:", a.count("Rastreio.notar"))
m = open(manifesto, encoding="utf-8").read()
if ".Rastreio$Checar" not in m:
    m = m.replace("</application>", """    <receiver
            android:name=".Rastreio$Checar"
            android:exported="false" />
        <activity
            android:name=".WifiQr"
            android:exported="false"
            android:screenOrientation="portrait"
            android:theme="@android:style/Theme.Black.NoTitleBar.Fullscreen" />
    </application>""", 1)
open(manifesto, "w", encoding="utf-8").write(m)
g = open("app/build.gradle", encoding="utf-8").read()
if "zxing" not in g:
    g = g.replace("implementation 'com.alphacephei:vosk-android:0.3.47@aar'",
                  "implementation 'com.alphacephei:vosk-android:0.3.47@aar'\n        implementation 'com.google.zxing:core:3.5.3'", 1)
    open("app/build.gradle", "w", encoding="utf-8").write(g)
print("Rastreio/Wi-Fi no manifesto e gradle:", m.count(".Rastreio$Checar"), m.count(".WifiQr"), g.count("zxing"))

# ===== Delivery: acompanha pedidos de comida pelas notificações =====
aviso = "app/src/main/java/com/ultron/app/AvisoService.java"
if os.path.exists(aviso):
    a = open(aviso, encoding="utf-8").read()
    if "Delivery.notar" not in a:
        a = a.replace("    Rastreio.notar(this, pacote, quem, texto); // códigos de rastreio",
                      "    Rastreio.notar(this, pacote, quem, texto); // códigos de rastreio\n    Delivery.notar(this, pacote, quem, texto); // pedidos de comida", 1)
        open(aviso, "w", encoding="utf-8").write(a)
    print("Delivery nas notificações:", a.count("Delivery.notar"))
m = open(manifesto, encoding="utf-8").read()
if ".Delivery$Atraso" not in m:
    m = m.replace("</application>", """    <receiver
            android:name=".Delivery$Atraso"
            android:exported="false" />
    </application>""", 1)
    open(manifesto, "w", encoding="utf-8").write(m)
print("Delivery no manifesto:", m.count(".Delivery$Atraso"))

# ===== Copiloto, vigia da rede e operação autônoma =====
m = open(manifesto, encoding="utf-8").read()
if ".Copiloto" not in m:
    if "FOREGROUND_SERVICE_LOCATION" not in m:
        m = m.replace("<application", '<uses-permission android:name="android.permission.FOREGROUND_SERVICE_LOCATION" />\n    <application', 1)
    m = m.replace("</application>", """    <service
            android:name=".Copiloto"
            android:exported="false"
            android:foregroundServiceType="location" />
        <receiver
            android:name=".Rede$Vigia"
            android:exported="false" />
        <receiver
            android:name=".Operacao$Relogio"
            android:exported="false" />
        <receiver
            android:name=".Atualizador$Diario"
            android:exported="false" />
        <receiver
            android:name=".Silencio$Fim"
            android:exported="false" />
    </application>""", 1)
    open(manifesto, "w", encoding="utf-8").write(m)
print("Copiloto/rede/operação no manifesto:", m.count(".Copiloto"), m.count(".Rede$Vigia"), m.count(".Operacao$Relogio"), m.count("FOREGROUND_SERVICE_LOCATION"))

# ===== Varredura de rede: escutar anúncios (mDNS) precisa da trava de multicast =====
m = open(manifesto, encoding="utf-8").read()
if "CHANGE_WIFI_MULTICAST_STATE" not in m:
    m = m.replace("<application", '<uses-permission android:name="android.permission.CHANGE_WIFI_MULTICAST_STATE" />\n    <application', 1)
    open(manifesto, "w", encoding="utf-8").write(m)
print("Multicast no manifesto:", m.count("CHANGE_WIFI_MULTICAST_STATE"))

# ===== Silêncio por pessoa: a notificação dela não é falada (vem antes do modo prioridade) =====
aviso = "app/src/main/java/com/ultron/app/AvisoService.java"
if os.path.exists(aviso):
    a = open(aviso, encoding="utf-8").read()
    alvo = "    // fica quieto no silencioso, no vibrar e durante ligações"
    if "Silencio.silenciado" not in a and alvo in a:
        a = a.replace(alvo, "    if (Silencio.silenciado(this, quem)) return; // silêncio por pessoa: não fala nem alerta\n" + alvo, 1)
        open(aviso, "w", encoding="utf-8").write(a)
    print("Silêncio nas notificações:", a.count("Silencio.silenciado"))

# ===== Modo prioridade: só anuncia quem você escolheu (e fura o silencioso) =====
aviso = "app/src/main/java/com/ultron/app/AvisoService.java"
if os.path.exists(aviso):
    a = open(aviso, encoding="utf-8").read()
    alvo = "    // fica quieto no silencioso, no vibrar e durante ligações"
    if "Prioridade.ativo" not in a and alvo in a:
        a = a.replace(alvo, """    if (Prioridade.ativo(this)) { // modo prioridade: só a pessoa escolhida é anunciada, até no silencioso
      if (!Prioridade.eh(this, quem)) return;
      AudioManager ap = (AudioManager) getSystemService(AUDIO_SERVICE);
      if (!pronto || (ap != null && ap.getMode() != AudioManager.MODE_NORMAL)) return; // em ligação, não
      String tp = texto.length() > 200 ? texto.substring(0, 200) + "..." : texto;
      tts.speak("Prioridade. Mensagem de " + quem + (onde != null ? " " + onde : nomeApp.isEmpty() ? "" : " no " + nomeApp) + ": " + tp,
          TextToSpeech.QUEUE_ADD, null, sbn.getKey());
      return;
    }
""" + alvo, 1)
        open(aviso, "w", encoding="utf-8").write(a)
    print("Prioridade nas notificações:", a.count("Prioridade.ativo"))

# ===== Conversa entre os dois apps: o recado chega por aqui =====
m = open(manifesto, encoding="utf-8").read()
if ".Dialogo$Recebe" not in m:
    m = m.replace("</application>", """    <receiver
            android:name=".Dialogo$Recebe"
            android:exported="true" />
    </application>""", 1)
    open(manifesto, "w", encoding="utf-8").write(m)
if 'android:name="com.jarvis.stark"' not in m:  # o Android 11+ só deixa "ver" o outro app se ele for declarado
    m = m.replace("<queries>", '<queries>\n        <package android:name="com.jarvis.stark" />', 1)
    open(manifesto, "w", encoding="utf-8").write(m)
print("Diálogo no manifesto:", m.count(".Dialogo$Recebe"), m.count('package android:name="com.jarvis.stark"'))
