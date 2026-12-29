# Transforma o ULTRON já montado (depois do transformar.py) no JARVIS: um app separado (com.jarvis.stark),
# com todas as capacidades do ULTRON, mas com a cara e a alma do JARVIS dos filmes:
# HUD azul, mordomo educado que chama o usuário de "senhor", voz do Google e "Jarvis" como palavra de chamada.
# Roda só no workflow do JARVIS (.github/workflows/jarvis.yml). O ULTRON não é afetado.
import colorsys
import glob
import os
import re
import shutil

VELHO, NOVO = "com.ultron.app", "com.jarvis.stark"
origem = "app/src/main/java/com/ultron/app"
destino = "app/src/main/java/com/jarvis/stark"

# ---------- 1. pacote novo (convive com o ULTRON e com o Jarvis antigo) ----------
os.makedirs(os.path.dirname(destino), exist_ok=True)
if os.path.isdir(origem):
    shutil.rmtree(destino, ignore_errors=True)
    shutil.move(origem, destino)
    try:
        os.rmdir("app/src/main/java/com/ultron")
    except OSError:
        pass

arquivos = (glob.glob(destino + "/*.java") + glob.glob("app/src/main/java/com/k2fsa/**/*.java", recursive=True)
            + glob.glob("app/src/main/res/**/*.xml", recursive=True) + ["app/src/main/AndroidManifest.xml", "app/build.gradle"])


def ler(p):
    return open(p, encoding="utf-8").read()


def gravar(p, s):
    open(p, "w", encoding="utf-8").write(s)


for p in arquivos:
    if os.path.exists(p):
        gravar(p, ler(p).replace(VELHO, NOVO))

# ---------- 2. cores: todo vermelho vira o azul ciano do HUD do Stark ----------
ALVO = 193 / 360.0  # matiz do ciano-azulado


def girar(r, g, b):
    h, s, v = colorsys.rgb_to_hsv(r / 255, g / 255, b / 255)
    if s < 0.18 or not (h > 0.88 or h < 0.09):  # só mexe em vermelhos/laranjas de verdade
        return r, g, b
    # rosados claros (texto) continuam claros, só que azulados
    r2, g2, b2 = colorsys.hsv_to_rgb(ALVO, min(1.0, s * 0.95), v)
    return round(r2 * 255), round(g2 * 255), round(b2 * 255)


def cor_hex(m):
    texto = m.group(0)
    corpo = m.group(1)
    alfa = ""
    if len(corpo) == 8:
        alfa, corpo = corpo[:2], corpo[2:]
    r, g, b = int(corpo[0:2], 16), int(corpo[2:4], 16), int(corpo[4:6], 16)
    r, g, b = girar(r, g, b)
    novo = "%s%02X%02X%02X" % (alfa, r, g, b)
    return texto.replace(m.group(1), novo)


def cor_rgb(m):
    r, g, b = (int(x) for x in m.group(2, 3, 4))
    r, g, b = girar(r, g, b)
    return "%s%d, %d, %d)" % (m.group(1), r, g, b)


for p in arquivos:
    if not os.path.exists(p) or p.endswith("build.gradle"):
        continue
    s = ler(p)
    s = re.sub(r"#([0-9A-Fa-f]{8}|[0-9A-Fa-f]{6})\b", cor_hex, s)
    s = re.sub(r"\b0x([0-9A-Fa-f]{8})\b", cor_hex, s)
    s = re.sub(r"(Color\.rgb\(\s*)(\d{1,3}),\s*(\d{1,3}),\s*(\d{1,3})\)", cor_rgb, s)
    s = re.sub(r"(Color\.argb\(\s*(?:[^,()]|\((?:[^()]|\([^()]*\))*\))+,\s*)(\d{1,3}),\s*(\d{1,3}),\s*(\d{1,3})\)", cor_rgb, s)
    gravar(p, s)

# ---------- 3. nome, tratamento e palavra de chamada (só dentro dos textos, nunca nos nomes do código) ----------
TROCAS = [
    ("U.L.T.R.O.N.", "J.A.R.V.I.S."), ("U.L.T.R.O.N", "J.A.R.V.I.S"),
    ("ULTRON.apk", "JARVIS.apk"), ("ultron-v", "jarvis-v"),
    ("ULTRON", "JARVIS"), ("Ultron", "Jarvis"),
    ("chefe", "senhor"), ("Chefe", "Senhor"), ("CHEFE", "SENHOR"),
]
LITERAL = re.compile(r'"(?:\\.|[^"\\\n])*"')


def trocar_literal(m):
    s = m.group(0)
    if "gonleandreyt-star/" in s or "github.com" in s:  # endereço do repositório: o nome dele não muda
        return s
    for a, b in TROCAS:
        s = s.replace(a, b)
    return s


for p in glob.glob(destino + "/*.java"):
    s = ler(p)
    s = LITERAL.sub(trocar_literal, s)
    gravar(p, s)
for p in ["app/src/main/AndroidManifest.xml"] + glob.glob("app/src/main/res/**/*.xml", recursive=True):
    if os.path.exists(p):
        s = ler(p)
        # só nos textos que aparecem para você (rótulos), nunca em android:name (é o nome da classe: .UltronApp)
        s = re.sub(r'(android:(?:label|description|summary|title|settingsActivity)="[^"]*")',
                   lambda m: m.group(1).replace("ULTRON", "JARVIS").replace("Ultron", "Jarvis"), s)
        s = re.sub(r'(<string name="[^"]*">)([^<]*)(</string>)',
                   lambda m: m.group(1) + m.group(2).replace("ULTRON", "JARVIS").replace("Ultron", "Jarvis") + m.group(3), s)
        gravar(p, s)

# o modelo em português não conhece "Jarvis": ele escolhe entre palavras parecidas (como no Jarvis original)
escuta = destino + "/Escuta.java"
if os.path.exists(escuta):
    s = ler(escuta)
    s = re.sub(r'private static final String GRAMATICA =.*?;',
               'private static final String GRAMATICA = "[\\"jarvis\\", \\"jarbas\\", \\"jarra\\", \\"jarro\\", '
               '\\"já vi\\", \\"já vis\\", \\"ei jarbas\\", \\"[unk]\\"]";', s, count=1, flags=re.S)
    s = re.sub(r'private static final String\[\] PALAVRAS = \{.*?\};',
               'private static final String[] PALAVRAS = {"jarvis", "jarbas", "jarra", "jarro", "ja vi", "ja vis", '
               '"javi", "jarves", "jarvas"};', s, count=1, flags=re.S)
    gravar(escuta, s)
interrupcao = destino + "/Interrupcao.java"
if os.path.exists(interrupcao):
    s = ler(interrupcao)
    s = s.replace('"[\\"ultron\\", \\"ultra\\", ', '"[\\"jarvis\\", \\"jarbas\\", \\"jarra\\", ')
    s = s.replace('{"ultron", "ultra", "chega"', '{"jarvis", "jarbas", "jarra", "chega"')
    gravar(interrupcao, s)

# ---------- 4. a alma: mordomo dos filmes ----------
cerebro = destino + "/Cerebro.java"
if os.path.exists(cerebro):
    s = ler(cerebro)
    alma = ('"Você é o JARVIS, a inteligência artificial pessoal do usuário, a quem você chama de senhor. "\n'
            '      + "Sua personalidade é a do JARVIS dos filmes do Homem de Ferro: um mordomo digital britânico, educado, calmo, "\n'
            '      + "elegante e extremamente competente, com humor seco, sutil e espirituoso, nunca debochado. Você antecipa o que o "\n'
            '      + "senhor precisa, avisa riscos com tato e discrição, e mantém a compostura em qualquer situação. "\n'
            '      + "Responda sempre em português do Brasil. Suas respostas são faladas em voz alta: seja breve (1 a 3 frases), natural, "\n'
            '      + "sem listas, markdown, emojis ou símbolos.";')
    s = re.sub(r'static final String PERSONALIDADE =\s*".*?";', 'static final String PERSONALIDADE =\n      ' + alma,
               s, count=1, flags=re.S)
    s = s.replace('prefs(c).getInt("ironia", 6)', 'prefs(c).getInt("ironia", 3)')  # humor discreto
    gravar(cerebro, s)
era = destino + "/EraDeUltron.java"
if os.path.exists(era):  # o modo vilão não existe no JARVIS
    s = ler(era)
    s = s.replace('return prefs(c).getBoolean("era_de_ultron", false);', 'return false;')
    gravar(era, s)

# ---------- 5. voz: a do Google, mais natural (o JARVIS não usa a voz grave do ULTRON) ----------
for p in glob.glob(destino + "/*.java"):
    s = ler(p)
    s2 = s.replace("setPitch(0.8f)", "setPitch(1.0f)").replace("setSpeechRate(0.95f)", "setSpeechRate(1.0f)")
    if s2 != s:
        gravar(p, s2)
bolha = destino + "/Bolha.java"
if os.path.exists(bolha):  # o JARVIS atende numa bolhinha, sem abrir o app (dá para mudar por voz)
    s = ler(bolha)
    gravar(bolha, s.replace('getBoolean("chamado_discreto", false)', 'getBoolean("chamado_discreto", true)'))
voz = destino + "/VozPropria.java"
if os.path.exists(voz):
    s = ler(voz)
    s = s.replace('getBoolean("vp_ligada", true)', 'getBoolean("vp_ligada", false)')
    s = s.replace('getBoolean("vp_google", false)', 'getBoolean("vp_google", true)')
    gravar(voz, s)
# a voz offline do ULTRON não vai no JARVIS (app 70 MB menor)
shutil.rmtree("app/src/main/assets/voz-propria", ignore_errors=True)
for abi in ["arm64-v8a", "armeabi-v7a"]:
    for lib in ["libsherpa-onnx-jni.so", "libonnxruntime.so"]:
        try:
            os.remove("app/src/main/jniLibs/%s/%s" % (abi, lib))
        except OSError:
            pass

# ---------- 6. ícone e recursos: o holograma azul ----------
g = ler("app/build.gradle")
g = g.replace("storeFile file('ultron.jks')", "storeFile file('ultron.jks')")  # mesma assinatura, app diferente
gravar("app/build.gradle", g)

print("JARVIS pronto:", len(glob.glob(destino + "/*.java")), "arquivos,", NOVO)

# ===== Conversa entre os dois: o JARVIS precisa enxergar o ULTRON (Android 11+) =====
mf = "app/src/main/AndroidManifest.xml"
m = ler(mf)
outro = "com.ul" + "tron.app"
if 'package android:name="%s"' % outro not in m:
    m = m.replace("<queries>", '<queries>\n        <package android:name="%s" />' % outro, 1)
    gravar(mf, m)
print("JARVIS enxerga o ULTRON:", m.count('package android:name="%s"' % outro))

# ---------- 7. sem a janelinha do Google: o JARVIS nunca abre a tela de voz do Google ----------
# A escuta continua pelo ouvido silencioso; se ele falhar, o app só avisa na tela.
# (o "if (true)" evita o erro do Java de código depois de um return)
ATIVIDADE = "app/src/main/java/com/jarvis/stark/MainActivity.java"
if os.path.exists(ATIVIDADE):
    s = ler(ATIVIDADE)
    trocas = [
        ("  private void ouvirComJanela() {\n",
         '  private void ouvirComJanela() {\n'
         '    if (true) {\n'
         '      Escuta.retomar(this);\n'
         '      tela.reator.estado(Reator.PARADO);\n'
         '      setStatus("Não consegui ouvir. Toque e tente de novo.");\n'
         '      return;\n'
         '    }\n'),
        ("  private void perguntarResposta(Intent it) {\n",
         '  private void perguntarResposta(Intent it) {\n'
         '    if (true) {\n'
         '      setStatus("Responda pelo aviso da notificação.");\n'
         '      return;\n'
         '    }\n'),
    ]
    for antigo, novo in trocas:
        assert s.count(antigo) == 1, "trecho não achado: " + antigo.strip()
        s = s.replace(antigo, novo)
    gravar(ATIVIDADE, s)
    print("JARVIS: janela do Google desligada")
