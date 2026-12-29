# قناة البيانات (تحديث من غير APK)

## إيه اللي بيتحدّث عن طريقها
ملفات بيانات بس: JSON وأصول بتتحمّل من ملفات. مش كود، مش صلاحيات، مش أيقونة التطبيق.

## الملفات المنشورة
ريلز `data-v1` في `sayofa-assistant-updates`، وكلها مسارات ثابتة:

- `manifest.json` — البيان: الحزمة، نطاق النسخ، بصمة الحمولة، وقايمة الملفات ببصماتها.
- `manifest.sig` — توقيع البيان بمفتاح شهادة التطبيق (`SHA256withRSA`، 256 بايت).
- `payload.zip` — الحمولة: الملفات بمساراتها النسبية.

## البناء والتوقيع
```bash
python3 tools/build-data-bundle.py <مجلد-الحمولة> <مجلد-الخرج> \
  --package com.sayofa.assistant --min-code 24 --max-code 9999999 --seq <رقم جديد> --note "إيه اللي اتغيّر"
SIGNING_KEYSTORE_PATH=... SIGNING_STORE_PASSWORD=... SIGNING_KEY_ALIAS=sayofa \
  tools/sign-data-manifest.sh <مجلد-الخرج>/manifest.json <مجلد-الخرج>/manifest.sig
SIGNING_KEYSTORE_PATH=... SIGNING_STORE_PASSWORD=... tools/verify-data-manifest.sh <مجلد-الخرج>/manifest.json <مجلد-الخرج>/manifest.sig
```

## ترتيب التحقق في التطبيق
١) توقيع البيان بمفتاح شهادة التطبيق → ٢) اسم الحزمة → ٣) نطاق النسخ → ٤) رقم التسلسل (ما ينقصش)
→ ٥) حجم الحمولة → ٦) بصمة الحمولة → ٧) المسارات مسموحة → ٨) بصمة كل ملف بعد فك الضغط
→ ٩) تبديل ذري مع الاحتفاظ بآخر نسخة شغالة → ١٠) علامة إقلاع، ولو مفيش تأكيد بيرجع لوحده.

## المسارات المسموحة
`models/`، `identity/`، `assets/` بس. أي مسار تاني بيترفض قبل أي كتابة.

## النشر
ارفع التلات ملفات على نفس الريلز. الريلز `data-v1` بيتعمل `prerelease` عشان `releases/latest`
يفضل بيشاور على آخر APK، وميتبوّظش فحص التحديث في التطبيق.
