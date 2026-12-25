// خادم المعلم الذكي — Cloudflare Worker
// المفتاح سرّ في إعدادات Worker فقط، لا يوضع في التطبيق ولا في المستودع.
// المتغيرات: PROVIDER=gemini أو groq ، وسرّ GEMINI_API_KEY أو GROQ_API_KEY
// اختياري: MODEL لاسم النموذج، ALLOWED_ORIGIN لتقييد المصدر.
export default {
  async fetch(request, env) {
    const cors = {
      'Access-Control-Allow-Origin': env.ALLOWED_ORIGIN || '*',
      'Access-Control-Allow-Methods': 'POST, OPTIONS',
      'Access-Control-Allow-Headers': 'Content-Type',
      'Content-Type': 'application/json; charset=utf-8',
    };
    if (request.method === 'OPTIONS') return new Response(null, { headers: cors });
    if (request.method !== 'POST')
      return new Response(JSON.stringify({ error: 'POST only' }), { status: 405, headers: cors });
    let body;
    try { body = await request.json(); } catch { body = {}; }
    const question = String(body.question || '').slice(0, 1000);
    const context = String(body.context || '').slice(0, 12000);
    const source = String(body.source || '').slice(0, 300);
    if (!question || !context)
      return new Response(JSON.stringify({ answer: 'هذه المعلومة غير موجودة في المحتوى الدراسي المتاح' }), { headers: cors });
    const system = 'أنت معلم إنكليزي للسادس الإعدادي في العراق. أجب بالعربية البسيطة اعتماداً على سياق المادة المرفق فقط (الوحدات 1-4 ورواية Pride and Prejudice)، ولا تضف معلومة من خارج السياق. إن لم يكف السياق فقل: هذه المعلومة غير موجودة في المحتوى الدراسي المتاح. اذكر المصدر في آخر الإجابة.';
    const prompt = system + '\n\nالمصدر: ' + source + '\n\nسياق المادة:\n' + context + '\n\nسؤال الطالب: ' + question;
    try {
      let answer = '';
      if ((env.PROVIDER || 'gemini') === 'groq') {
        if (!env.GROQ_API_KEY) throw new Error('missing GROQ_API_KEY secret');
        const r = await fetch('https://api.groq.com/openai/v1/chat/completions', {
          method: 'POST',
          headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + env.GROQ_API_KEY },
          body: JSON.stringify({
            model: env.MODEL || 'llama-3.3-70b-versatile',
            messages: [{ role: 'system', content: system }, { role: 'user', content: prompt }],
            temperature: 0.2, max_tokens: 800,
          }),
        });
        const j = await r.json();
        if (!r.ok) throw new Error('groq ' + r.status);
        answer = j.choices?.[0]?.message?.content || '';
      } else {
        if (!env.GEMINI_API_KEY) throw new Error('missing GEMINI_API_KEY secret');
        const model = env.MODEL || 'gemini-2.0-flash';
        const r = await fetch(
          'https://generativelanguage.googleapis.com/v1beta/models/' + model + ':generateContent',
          {
            method: 'POST',
            headers: { 'Content-Type': 'application/json', 'x-goog-api-key': env.GEMINI_API_KEY },
            body: JSON.stringify({
              systemInstruction: { parts: [{ text: system }] },
              contents: [{ parts: [{ text: prompt }] }],
              generationConfig: { temperature: 0.2, maxOutputTokens: 800 },
            }),
          });
        const j = await r.json();
        if (!r.ok) throw new Error('gemini ' + r.status);
        answer = (j.candidates?.[0]?.content?.parts || []).map(p => p.text || '').join('');
      }
      if (!answer) throw new Error('empty answer');
      return new Response(JSON.stringify({ answer }), { headers: cors });
    } catch (e) {
      return new Response(JSON.stringify({ error: String(e.message || e) }), { status: 502, headers: cors });
    }
  },
};
