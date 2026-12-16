#!/usr/bin/env python3
"""🎨 Genera los íconos elegibles de AsunaChat a partir de la carpeta iconos/.

Pon cada ícono como PNG cuadrado (ideal 432x432 o más) en iconos/ y su nombre en iconos/nombres.json:
  [{"archivo": "001.png", "nombre": "Oro rosa", "lleno": false}, ...]
  "lleno": true  → el dibujo ya está pensado para llenar todo el ícono (108 dp, lo importante en el centro).
  "lleno": false → es un ícono normal (cuadrado redondeado): se centra y alrededor se pinta su color de fondo.
Luego corre:  python3 herramientas/iconos.py
Crea: app/src/main/res/drawable-nodpi/icono_NNN.webp, mipmap-anydpi-v26/icono_NNN.xml,
      los <activity-alias> del AndroidManifest (entre las marcas ICONOS) y Iconos.kt (la lista del selector).
"""
import json, os, re
from PIL import Image

RAIZ = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ORIGEN = os.path.join(RAIZ, 'iconos')
RES = os.path.join(RAIZ, 'app/src/main/res')
MANIFIESTO = os.path.join(RAIZ, 'app/src/main/AndroidManifest.xml')
KT = os.path.join(RAIZ, 'app/src/main/java/com/asuna/chat/Iconos.kt')

lista = json.load(open(os.path.join(ORIGEN, 'nombres.json'), encoding='utf-8'))
os.makedirs(os.path.join(RES, 'drawable-nodpi'), exist_ok=True)
os.makedirs(os.path.join(RES, 'mipmap-anydpi-v26'), exist_ok=True)
# Se borran los generados antes (por si se quitó alguno)
for carpeta, patron in (('drawable-nodpi', r'^icono_\d{3}\.(png|webp)$'), ('mipmap-anydpi-v26', r'^icono_\d{3}\.xml$')):
    for f in os.listdir(os.path.join(RES, carpeta)):
        if re.match(patron, f): os.remove(os.path.join(RES, carpeta, f))

alias, filas, colores = [], [], []
for i, ic in enumerate(lista, 1):
    clave = f'icono_{i:03d}'
    img = Image.open(os.path.join(ORIGEN, ic['archivo'])).convert('RGBA')
    lado = min(img.size); img = img.crop(((img.width - lado) // 2, (img.height - lado) // 2, (img.width + lado) // 2, (img.height + lado) // 2))
    # Alta calidad: 768 px (1024 px el predeterminado, que también sale en grande al abrir la app)
    lado_px = 1024 if ic.get('grande') else 768
    img.resize((lado_px, lado_px), Image.LANCZOS).save(os.path.join(RES, 'drawable-nodpi', clave + '.webp'), 'WEBP', quality=90, method=4)
    # Ícono adaptable (el celular le pone su forma: círculo, gota, cuadrado…)
    if ic.get('lleno', True):
        capas = f'    <background android:drawable="@drawable/{clave}" />\n    <foreground android:drawable="@android:color/transparent" />\n'
    else:
        # Color de fondo: el del borde del propio ícono (un poco hacia adentro de la esquina redondeada)
        r, g, b, _ = img.resize((432, 432)).getpixel((40, 216))
        colores.append(f'    <color name="{clave}_fondo">#{r:02X}{g:02X}{b:02X}</color>')
        capas = (f'    <background android:drawable="@color/{clave}_fondo" />\n'
                 f'    <foreground>\n        <inset android:drawable="@drawable/{clave}" android:inset="16.7%" />\n    </foreground>\n')
    open(os.path.join(RES, 'mipmap-anydpi-v26', clave + '.xml'), 'w').write(
        '<?xml version="1.0" encoding="utf-8"?>\n<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n' + capas + '</adaptive-icon>\n')
    alias.append(f'''        <activity-alias android:name=".Icono{i:03d}" android:targetActivity=".MainActivity" android:enabled="false" android:exported="true"
            android:icon="@mipmap/{clave}" android:roundIcon="@mipmap/{clave}">
            <intent-filter><action android:name="android.intent.action.MAIN" /><category android:name="android.intent.category.LAUNCHER" /></intent-filter>
        </activity-alias>''')
    nombre = ic['nombre'].replace('\\', '\\\\').replace('"', '\\"')
    filas.append(f'        Icono(".Icono{i:03d}", "{nombre}", R.drawable.{clave}),')

open(os.path.join(RES, 'values', 'iconos_colores.xml'), 'w').write(
    '<?xml version="1.0" encoding="utf-8"?>\n<!-- Creado por herramientas/iconos.py -->\n<resources>\n' + '\n'.join(colores) + '\n</resources>\n')
m = open(MANIFIESTO, encoding='utf-8').read()
m = re.sub(r'(<!-- ICONOS: inicio[^>]*-->\n).*?(\s*<!-- ICONOS: fin -->)', lambda x: x.group(1) + '\n'.join(alias) + x.group(2), m, flags=re.S)
open(MANIFIESTO, 'w', encoding='utf-8').write(m)
open(KT, 'w', encoding='utf-8').write('''package com.asuna.chat

// ⚠️ Archivo creado por herramientas/iconos.py: no lo edites a mano (cambia iconos/ y vuelve a correrlo).
/** Los íconos que se pueden elegir en Perfil › Apariencia › Ícono de la app. */
object ListaIconos {
    data class Icono(val alias: String, val nombre: String, val imagen: Int)
    val todos = listOf(
''' + '\n'.join(filas) + '''
    )
}
''')
print(f'✅ {len(lista)} íconos listos')
