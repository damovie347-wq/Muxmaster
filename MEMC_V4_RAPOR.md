# MEMC v4 raporu: hale ve görüntü kalitesi

## Ölçüm nasıl yapıldı, neyi kapsamıyor
Ekteki görüntüler tek kare olduğu için video üstünde ölçüm yapılamadı. Ara karesi kesin bilinen
11 test sahnesi üretildi (gerçek fotoğraf katmanları, 2D, 3D, kamera kayması, desen, altyazı,
ekran görüntüsünden karanlık sahne) ve uygulamanın gerçek shader'ları Mesa OpenGL ES 3.0 üzerinde
(CPU öykünücüsü) motorla aynı geçiş sırasında, 1920x1080 ve 384 analiz boyutunda çalıştırıldı.
Her sahnede t = 0,4 / 0,5 / 0,8 ara kareleri gerçeğiyle karşılaştırıldı.
Eski sürümün çıktısında ekran görüntülerindekine benzer keskin kenarlı bloklar görüldü.

## Kök neden
1. Tek bir simetrik vektör alanı ara ana göre hesaplanıyordu. Nesnenin kapattığı ya da açtığı
   yerde iki karede birden karşılığı olan eşleşme yoktur; arama rastgele ya da nesneye ait bir
   vektör seçiyor, arka plan nesneyle sürükleniyordu (hale).
2. Kapanma maskesi de aynı hatalı alandan türetiliyordu. Uyuşmayan piksel tek tarafa sert geçince
   keskin kenarlı yamalar oluşuyordu.
3. "Sabit piksel / düşük güven" kuralları aynı bölgede kaydırılmış ve kaydırılmamış pikselleri
   karıştırıyordu.
4. Görüntü kalitesi: dekoder tamponu videodan büyükse (1080p için 1088 satır) Android'in
   SurfaceTexture matrisi görüntüyü hafifçe büyütüp yeniden örnekler. Benzetimde bu tek başına
   keskinliği %4-23 düşürdü. MEMC açıkken gerçek kareleri de etkiler. Cihazındaki tamponun dolgulu
   olduğu varsayımdır; telefonda doğrulanmadı.

## Yapılanlar
- İki ayrı alan (ileri ve geri), her biri gerçek bir karenin ızgarasında.
- İleri-geri tutarlılık denetimi; güvenilmez vektörler aynı renkteki komşulardan doldurulur,
  alan renk kılavuzlu büyütülür.
- Her çıkış karesinde vektörler küçük çözünürlükte ara ana yansıtılır; kapalı kalan taraftan
  örnek alınmaz. Sonra 3x3 vektör medyanı uygulanır.
- Sabit altyazı/logo katmanı: eşleştirmeden çıkarılır, kaydırılmaz, arka plana sürüklenmez.
- İnce desende "katlanmış" kaymaya karşı kamera hareketiyle eşitlik bozma.
- `MemcCrop.kt`: matristeki daraltma yalnızca kesin tanınırsa geri alınır. Android'in hesabı
  taklit edilerek 1368 boyut birleşiminde sınandı.

Kare zamanlaması, arayüz, oynatıcı ve diğer özelliklere dokunulmadı.

Değişen dosyalar: `memc/MemcShaders.kt`, `memc/MemcGlEngine.kt`, `memc/MemcCrop.kt` (yeni),
`DEGISIKLIKLER.md`, `MEMC_V4_RAPOR.md` (yeni).

## Eski → yeni ölçüm
Yüksek olan iyidir; yalnız "bozuk piksel" sütununda düşük olan iyidir (hatası 40/255'i aşan
piksel oranı). "Hale bandı" hareketli nesne kenarı ve yazı çevresidir.

| Sahne | PSNR (dB) | SSIM | Hale bandı PSNR | En kötü %1 bölge | Bozuk piksel % |
|---|---|---|---|---|---|
| Gerçek doku: yürüyen figür | 31,8 → 34,1 | 0,979 → 0,987 | 20,0 → 22,4 | 15,4 → 17,8 | 0,85 → 0,46 |
| Gerçek doku: kamera kayması | 43,5 → 50,1 | 0,992 → 0,998 | — → — | 27,1 → 35,0 | 0,07 → 0,01 |
| Kayma + ters yönde nesne | 38,8 → 43,1 | 0,992 → 0,997 | 24,2 → 28,6 | 22,0 → 26,2 | 0,23 → 0,08 |
| Çok hızlı kol/el | 33,7 → 35,7 | 0,990 → 0,992 | 21,2 → 23,3 | 14,7 → 16,5 | 0,41 → 0,26 |
| 2D çizgi film | 27,8 → 28,1 | 0,988 → 0,987 | 15,9 → 15,6 | 11,0 → 11,7 | 0,71 → 0,69 |
| 2D dönen halkalar + figür | 26,6 → 29,0 | 0,992 → 0,990 | 12,1 → 15,1 | 7,8 → 11,3 | 0,46 → 0,44 |
| 3D küp + zemin | 32,9 → 34,9 | 0,954 → 0,967 | 28,9 → 30,0 | 21,7 → 23,8 | 0,52 → 0,27 |
| İnce çizgi/dama deseni | 7,8 → 24,9 | 0,355 → 0,953 | 8,7 → 13,8 | 4,8 → 9,5 | 47,31 → 1,75 |
| Hızlı kayan zemin + altyazı | 35,3 → 36,6 | 0,988 → 0,996 | 25,8 → 26,3 | 17,2 → 18,0 | 0,30 → 0,16 |
| Ayrıntılı zemin + altyazı | 30,2 → 33,4 | 0,973 → 0,991 | 21,7 → 23,3 | 15,1 → 18,7 | 1,10 → 0,36 |
| Karanlık, grenli sahne | 36,7 → 36,2 | 0,854 → 0,851 | 32,8 → 31,5 | 24,4 → 23,8 | 0,11 → 0,17 |
| **Ortalama** | 31,4 → 35,1 | 0,914 → 0,974 | 21,1 → 23,0 | 16,5 → 19,3 | 4,73 → 0,42 |
| **Ortalama (desen hariç)** | 33,7 → 36,1 | 0,970 → 0,976 | 22,5 → 24,0 | 17,7 → 20,3 | 0,48 → 0,29 |

Sağlamlık denemeleri (yeni sürüm): duran görüntü ve sahne kesmesi birebir gerçek kare; 1,3 px
yavaş ve 110 px hızlı kayma, kararma ve ayarlamada kullanılmayan iki sahne sorunsuz.

## GPU yükü
| Ölçü | Eski | Yeni |
|---|---|---|
| Analiz, doku okuması / kaynak kare | 20,6 M | 19,4 M |
| Çizim, doku okuması / çıkış karesi | 21,9 M | 16,4 M |
| 24→60 oynatmada saniyede okuma | 1,28 G | 1,06 G |
| CPU öykünücüsünde analiz süresi | 75 ms | 133 ms |
| CPU öykünücüsünde çizim süresi | 100 ms | 96 ms |
| Öykünücüde 24→60 bir saniyelik iş | 6,6 s | 7,8 s |

İki ölçü analizde çelişiyor. Okuma sayısı yalnız gerçekten yürütülen okumaları sayar; öykünücü
süresi ise dallanan shader'ları daha pahalı gösterir ve aritmetik yükü de içerir. Telefondaki
gerçek süre ikisinden de farklı olabilir ve **ölçülmedi**. Analizin eskisinden ağır çıkması
mümkündür. Takılma ya da ısınma olursa MEMC kalitesini "Düşük Isı" yap.
Bellek kullanımı bir miktar arttı (halkadaki her kare için ek analiz dokuları).

## Kalan sorunlar
- Hale sıfır değil. Yürüyen figür, hızlı kol ve dönen çizimlerde nesne kenarında küçük blok
  saçakları kalıyor (1080p'de vektör ızgarası yaklaşık 5 px).
- Kendi kalınlığından çok daha hızlı hareket eden ince parçalar kopabilir.
- Ayrıntılı ve hareketli zemindeki altyazıda harf kenarında küçük kırıntılar olabilir. Yazı iki
  kare çiftinden sonra tanınır (belirdiği ilk anda korunmaz).
- Karanlık grenli sahnede eski sürümün biraz gerisinde. 2D çizgi film ve halkalarda SSIM, çizgi
  filmde hale bandı çok az düşük.
- Çok sık çizgili desenlerde artık büyük ölçüde doğru, ama kusursuz değil.
- MEMC yolu 8 bit çalışır; HDR videoda renk/parlaklık farkı olabilir (eskiden de böyleydi).

## Test edilemeyenler
- **Kotlin derlenmedi** (derleyici yoktu). Elle gözden geçirildi, parantez dengesi denetlendi.
  İlk gerçek derleme GitHub Actions'ta olacak.
- Shader'lar Mesa'nın GLSL ES 3.0 derleyicisinde derlendi; Mali/Adreno sürücüsünde denenmedi.
  Derlenmezse uygulama MEMC'siz (pass-through) oynatmaya düşer ve durum satırında bunu yazar.
- Gerçek video, cihazda akıcılık, ısınma, OES okuma yolu ve dolgulu tampon düzeltmesi.
