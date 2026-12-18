// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e5c

import java.security.MessageDigest

/** The only page: no external resources; the policy allows exactly its own style and script. */
internal object Page {
    private const val STYLE = "body{font-family:sans-serif;max-width:30em;margin:1em auto;padding:0 1em}" +
        "section{margin:1.5em 0}input,button{font-size:1em;margin:.3em 0}#status{font-weight:bold}"

    private const val SCRIPT = """
const status = document.getElementById('status');
const say = t => { status.textContent = t; };
const names = {RENDERING: 'Preparando', QUEUED: 'En cola', RESERVED: 'Imprimiendo', STARTED: 'Imprimiendo',
  COMPLETED: 'Enviado a la impresora', UNCERTAIN: 'Resultado incierto: revisa la impresora',
  VOID: 'Anulado: vuelve a enviarlo', REJECTED: 'Rechazado', FAILED: 'No se pudo preparar'};
const errors = {401: 'Este navegador no está emparejado', 403: 'Petición rechazada', 409: 'La cola no admite trabajos',
  413: 'Imagen demasiado grande (máximo 20 MiB)', 415: 'Solo JPEG o PNG', 429: 'Cola llena: espera'};
const post = (path, body) => fetch(path, {method: 'POST', headers: {'X-MotoPrint': '1'}, body: body});
document.getElementById('pair').onclick = async () => {
  try {
    const r = await post('/pair', document.getElementById('code').value.trim());
    say(r.ok ? 'Emparejado' : 'Código no válido');
  } catch (e) { say('Sin conexión con el servidor'); }
};
async function follow(job) {
  try {
    const r = await fetch('/status?job=' + job, {headers: {'X-MotoPrint': '1'}});
    if (!r.ok) { say(errors[r.status] || 'Error ' + r.status); return; }
    const s = await r.json();
    say((names[s.state] || s.state) + (s.reason ? ': ' + s.reason : ''));
    if (['RENDERING', 'QUEUED', 'RESERVED', 'STARTED'].includes(s.state)) setTimeout(() => follow(job), 2000);
  } catch (e) { say('Sin conexión con el servidor'); }
}
async function check(size) {
  const r = await fetch('/precheck?bytes=' + size, {headers: {'X-MotoPrint': '1'}});
  if (!r.ok) return {ok: false, motivo: errors[r.status] || 'Error ' + r.status};
  return r.json();
}
async function explain(message, size) {
  say(message);
  try {
    const c = await check(size);
    if (!c.ok) say(message + '. ' + c.motivo);
  } catch (e) { say(message + '. Sin conexión con el servidor'); }
}
document.getElementById('send').onclick = async () => {
  const file = document.getElementById('file').files[0];
  if (!file) { say('Elige una imagen'); return; }
  say('Comprobando');
  try {
    const c = await check(file.size);
    if (!c.ok) { say(c.motivo); return; }
  } catch (e) { say('Sin conexión con el servidor'); return; }
  say('Enviando');
  try {
    const r = await post('/upload', file);
    if (r.status !== 202) { await explain(errors[r.status] || 'Error ' + r.status, file.size); return; }
    follow((await r.json()).job);
  } catch (e) { await explain('No se pudo enviar la imagen', file.size); }
};
"""

    val HTML: String = """<!DOCTYPE html>
<html lang="es"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>Imprimir en la L120</title><style>$STYLE</style></head><body>
<h1>Imprimir en la L120</h1>
<section><h2>Emparejar</h2><p>Pulsa «Emparejar» en el teléfono y escribe el código.</p>
<input id="code" inputmode="numeric" maxlength="8" autocomplete="off" aria-label="Código"> <button id="pair">Emparejar</button></section>
<section><h2>Enviar una imagen</h2><p>JPEG o PNG, hoja carta.</p>
<input id="file" type="file" accept="image/jpeg,image/png"> <button id="send">Imprimir</button></section>
<p id="status" role="status"></p>
<script>$SCRIPT</script></body></html>
"""

    private fun source(text: String) = "'sha256-" + Base64Compat.encode(MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))) + "'"

    val POLICY: String = "default-src 'none'; script-src ${source(SCRIPT)}; style-src ${source(STYLE)}; " +
        "connect-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'"
}

/** java.util.Base64 is absent before API 26. */
internal object Base64Compat {
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    fun encode(data: ByteArray): String {
        val out = StringBuilder()
        var i = 0
        while (i < data.size) {
            val n = minOf(3, data.size - i)
            var v = 0
            for (k in 0..2) v = (v shl 8) or (if (k < n) data[i + k].toInt() and 255 else 0)
            for (k in 0..3) out.append(if (k <= n) ALPHABET[(v shr (18 - 6 * k)) and 63] else '=')
            i += 3
        }
        return out.toString()
    }
}
