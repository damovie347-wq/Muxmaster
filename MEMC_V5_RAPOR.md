# Muxmaster MEMC v5: hale ve blok bozulması

## Sonuç

24 test sahnesinde, v4 (gönderdiğiniz sürüm) ile karşılaştırma:

| Ölçüm (ortalama) | v4 | v5 |
|---|---|---|
| PSNR (dB, yüksek iyi) | 31,93 | 34,72 |
| SSIM (yüksek iyi) | 0,954 | 0,962 |
| Hareket kenarında PSNR (dB) | 24,59 | 27,81 |
| En kötü %1 bölge PSNR (dB) | 16,14 | 19,31 |
| Belirgin hatalı piksel (%) | 1,40 | 0,99 |
| Sahte kenar: hale/blok (%) | 0,283 | 0,117 |
| Keskinlik / gerçek kare (1 = aynı) | 1,030 | 0,992 |

Sahte kenar (gerçek karede olmayan hale/blok kenarı) **%59 azaldı**. Hale tamamen yok olmadı; kalanlar aşağıda.

Ortalamayı doğru okumak için: PSNR ve hareket kenarı artışının büyük kısmı sentetik kamera kayması sahnelerinden geliyor. **Yalnız 9 gerçek çekim sahnesinde** PSNR 30,4 → 31,3 dB, hareket kenarı 24,5 → 25,4 dB, sahte kenar %64 az (0,492 → 0,178), belirgin hatalı piksel %29 az.

## Halenin kök nedeni (v4 kodunda)

1. **Hareket bulunamıyordu.** v4'ün hareket haritasında, yürüyen adamın koyu gövdesine arka planın hareketi atanmış durumda. Koddan çıkardığım neden: eşleştirme 3x3 örneklik küçük bir pencereyle yapılıyor, ayrıca `sad(vec2(0.0)) < 0.003` kısayolu koyu ya da az dokulu bölgeyi "duruyor" sayıyor.
2. **Hata blok olarak görünüyordu.** Son çizim, vektörü ve kare payını analiz texel'inden en yakın komşuyla okuyordu (`at = floor(...)`). Her vektör hatası sert kenarlı bir kare oluyordu.
3. **Kapanan/açılan alanda karar texel texel sertti.** Komşu texel'ler farklı adayları seçtiği için nesne kenarı parçalanıyordu.

## Ne değişti

Yalnız iki kod dosyası: `memc/MemcShaders.kt` ve `memc/MemcGlEngine.kt`. Kare zamanlaması, VSync, arayüz ve oynatıcı koduna dokunulmadı.

- **Hareket araması:** blok eşleştirme yerine 8x8 yama + gradyan inişi (alt-piksel), 3 seviyeli piramit, iki yönlü. Karşılaştırma yamanın ortalaması çıkarılarak yapılıyor, karanlık bölge artık "duruyor" sayılmıyor.
- **Yoğun alan:** her piksel komşu yamaları kendi renk hatasına göre ağırlıklandırıyor, ardından renk kılavuzlu temizlik.
- **Ara ana taşıma:** vektör alanı GPU'da ağ olarak sıçratılıyor (derinlik testli). Gerilen, yani açılan bölgeler gerçek yüzeylere yeniliyor.
- **Son çizim:** vektörler sürekli okunuyor. Hareket sınırında 4 komşunun *tahminleri* karıştırılıyor, vektörleri değil.
- **Tekrarlı desen:** birkaç periyot ötedeki sahte eşleşme için ayrı kural.
- **Altyazı:** harfin ince konturu artık arka plana sürüklenmiyor (yazı eşiği 0,5'ten 0,92'ye).
- **Düşük Isı kademesi (320):** kaybolan hızlı küçük nesne için kurtarma araması.

İncelemenizi istediğiniz fikirler:
- Ayrı ileri/geri alan ve tutarlılık denetimi v4'te vardı, korundu.
- Yazı maskesini aramanın dışında tutmak da vardı, korundu.
- Vektörü renk kenarına oturtmak güçlendirildi (yoğunlaştırma, temizlik, sınır karışımı).

## Ölçüm yöntemi

Ortadaki kare çıkarılıp komşularından yeniden üretildi (t = 0,5) ve gerçeğiyle karşılaştırıldı. Motorun **gerçek Kotlin kodu** sahte Android sınıflarıyla çalıştırıldı, ürettiği GL çağrıları Mesa OpenGL ES 3'te (yazılım GPU) oynatıldı.

| Sahne | PSNR (dB) | Hareket kenarı PSNR | Sahte kenar (%) |
|---|---|---|---|
| Yürüyen insan | 25,7 → 27,7 | 19,7 → 21,6 | 0,373 → 0,187 |
| Hareketli araçlar | 24,2 → 26,9 | 22,1 → 24,4 | 0,835 → 0,213 |
| Bisikletli | 32,6 → 32,7 | 24,4 → 24,6 | 0,166 → 0,023 |
| Sokak + korkuluk | 31,0 → 31,0 | 22,9 → 22,8 | 0,121 → 0,050 |
| Neredeyse durağan sokak | 46,3 → 46,4 | 46,8 → 46,8 | 0,000 → 0,000 |
| Yayalar 1 | 27,4 → 28,1 | 15,6 → 16,2 | 0,172 → 0,083 |
| Yayalar 2 | 28,8 → 29,2 | 17,9 → 18,4 | 0,244 → 0,123 |
| Araçta yüz | 37,1 → 37,5 | 33,7 → 34,8 | 0,022 → 0,007 |
| Hızlı el + ağaç | 20,2 → 22,0 | 17,5 → 19,4 | 2,493 → 0,912 |
| 3D tavşan (hızlı kol) | 37,3 → 37,2 | 26,4 → 25,1 | 0,012 → 0,002 |
| 3D tavşan 2 | 36,6 → 37,1 | 28,8 → 29,0 | 0,008 → 0,001 |
| 3D karakter | 37,0 → 37,1 | 27,4 → 27,4 | 0,002 → 0,000 |
| 3D karakter 2 | 40,9 → 40,9 | 49,3 → 49,2 | 0,000 → 0,000 |
| 2D çizgi film* | 24,2 → 27,7 | 13,2 → 15,7 | 0,500 → 0,203 |
| 2D dönen halkalar* | 21,2 → 21,9 | 11,5 → 12,0 | 0,623 → 0,392 |
| Kamera kayması yavaş* | 46,9 → 50,8 | 35,0 → 46,3 | 0,000 → 0,000 |
| Kamera kayması hızlı* | 29,8 → 50,5 | 17,4 → 38,2 | 0,107 → 0,000 |
| Kayma + ters yönde figür* | 33,9 → 56,2 | 14,5 → 42,0 | 0,007 → 0,000 |
| Fon üstünde yürüyen figür* | 39,5 → 39,5 | 28,2 → 28,2 | 0,061 → 0,006 |
| Hızlı dönen kol* | 31,3 → 32,5 | 20,6 → 21,7 | 0,138 → 0,064 |
| Şerit/dama deseni* | 21,2 → 21,9 | 21,1 → 21,4 | 0,352 → 0,280 |
| Altyazı + hızlı kayma* | 30,2 → 33,1 | 20,3 → 22,9 | 0,159 → 0,099 |
| Altyazı + gerçek video* | 25,5 → 27,8 | 19,7 → 22,1 | 0,388 → 0,157 |
| Karanlık, grenli* | 37,3 → 37,6 | 36,0 → 37,1 | 0,000 → 0,000 |
| **Ortalama** | **31,93 → 34,72** | **24,59 → 27,81** | **0,283 → 0,117** |

\* Sentetik ya da üzerine yapay öğe eklenmiş sahne. Diğerleri açık örnek videolardan (gerçek çekim ve 3D animasyon).

Ölçümler 12,5 fps kaynak gibi davranır (her ikinci kare atılır), yani hareket gerçek 24-30 fps videodan büyüktür.

## GPU yükü

| | v4 | v5 |
|---|---|---|
| Analiz, doku okuması / kaynak kare | 23,2 M | 18,7 M (-%19) |
| Çizim, doku okuması / ara kare (960x544) | 7,4 M | yaklaşık 7,4 M (aynı) |
| Analiz süresi, yazılım GPU | 1 | 0,53-0,57 |
| Çizim süresi, yazılım GPU | 1 | 0,89-1,14 |
| Geçiş (draw call): analiz / çizim | 30 / 3 | 46 / 5 |

Toplamda yük azaldı. Çizim tarafı ise azalmadı: 1080p'de süre yaklaşık %9 fazla ölçüldü. Geçiş sayısı da arttı; mobil GPU'da bunun bedeli okuma sayısında görünmez. **Gerçek telefonda ısı, pil ve kare düşmesi ölçülmedi.**

## Görüntü kalitesi düşüşü

Testte gerçek kareler ve durağan görüntü piksel piksel aynı geçiyor (v4'te de öyle). Görülen kalite kaybı ara karelerden geliyordu: bloklar ve yumuşama. Telefonda **durağan** bir sahnede MEMC açık/kapalı arasında renk veya netlik farkı görürseniz neden başka yerdedir (cihazın video dokusu dönüşümü). Bunu test edemedim.

## Kalan sorunlar

- **Hızlı el + karmaşık doku** (`docs/memc_v5/4_kalan_sorunlar.png`): v4'ten iyi, ama parmaklar hâlâ eriyor.
- **Altyazı + hızlı kayan arka plan** (`3_altyazi.png`): harf çevresinde soluk kırıntılar kalıyor. Harfin arkasındaki görüntü iki karede de yok.
- **İnce, hızlı dönen uzuv** (`2_arac_ve_cizgifilm.png`, çizgi filmin kolu): benekler var.
- **3D tavşanın hızlı kolu:** tek gerileyen sahne. Hareket kenarı PSNR 26,4'ten 25,2'ye indi. Hale yok, ama pati v4'ten biraz yumuşak.
- **Film greni:** ara karelerde gren daha çok düzleşiyor (keskinlik 0,89'dan 0,83'e). Grenli filmde hafif titreşim gibi algılanabilir.
- **Düşük Isı modu, hızlı kol sahnesi:** PSNR 33,1'den 32,2'ye indi (sahte kenar ise daha az). Aynı modda denenen diğer dört sahne 1,4-2,3 dB iyileşti.

## Doğrulananlar

- Kotlin, `android.jar` (API 34) ile tür denetiminden geçti (`MemcSurfaceView.kt` değişmedi, dahil edilmedi).
- 36 shader `glslangValidator` ve Mesa ile derlendi.
- Durağan görüntü, sahne kesmesi, RGBA8 yedek yolu, akış ortasında boyut değişimi denendi.

## Doğrulanamayanlar

- Tam APK derlemesi (GitHub Actions'ta derlenecek).
- Adreno/Mali sürücü davranışı, gerçek cihaz performansı.
- Sizin videolarınız. Elimde yalnız ekran görüntüleri vardı; onların v4'ten mi daha eski sürümden mi alındığını bilmiyorum.

## Telefonda deneme

Aynı üç sahneyi (kutu tutan el, koşan adam, halkalar) Otomatik modda açın. Sorun kalırsa 5-10 saniyelik özgün klibi gönderin: ekran görüntüsünden ara kare ölçülemiyor.
