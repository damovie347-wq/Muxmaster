# MEMC v6: v4 performansına dönüş

**v5'i kullanmayın.** Telefonda kare düşürüyor ve cihazı ısıtıyor.
v6, sizin v4 sürümünüz ve üç küçük değişiklikten oluşur. `MemcGlEngine.kt` v4 ile birebir aynıdır.

## v5 neden ağırdı

Hareket araması tek pikselde 1618 doku okuması yapabiliyordu (v4'te 771) ve her pikselde beş büyük geçici dizi tutuyordu.
Geçiş sayısı da artmıştı. Bunlar en olası nedenler; telefonda ölçülemedi. Ölçümü bilgisayar işlemcisinde çalışan
yazılım GPU'da yapmıştım, orada bu işler ucuz olduğu için yanlış sonuç verdi.

## v6'daki değişiklikler

1. İkinci kare yalnız yavaş harekette 5 örnekle okunur (daha az okuma).
2. Yazı eşiği 0,5 yerine 0,75 (altyazı konturu daha az sürüklenir).
3. Amiral gemisi GPU, Otomatik mod: analiz 480 yerine 384.

## GPU yükü (1080p, doku okuması, v4 → v6)

| Cihaz sınıfı | Analiz / kaynak kare | Çizim / ara kare |
|---|---|---|
| S10+ | 27,7 M → 27,7 M (aynı) | 24,6 M → 22,4 M (%9 az) |
| Tab S9 | 40,3 M → 27,7 M (%31 az) | 24,9 M → 22,4 M (%10 az) |

Geçiş sayısı v4 ile aynıdır. S10+ için v4 ve v6'nın GPU komut dizisi yalnız son çizim shader'ında ayrılır.

## Görüntü

- **S10+:** v4 ile aynı (desen sahnesinde 0,08 dB fark, altyazıda hafif iyileşme). v5'teki hale kazancı **yoktur**.
- **Tab S9, 9 gerçek çekim sahnesi:** PSNR 30,0 → 30,4 dB, sahte kenar %0,57 → %0,49.
- **Tab S9, geride kalanlar (sentetik):** ters yönlü kayma 52,8 → 33,9 dB, 2D çizgi film 25,8 → 24,2,
  fon üstünde figür 41,0 → 39,5, yavaş kayma 48,1 → 46,9, dönen halkalar 21,9 → 21,2.
  Eski davranışı isterseniz `DeviceCapabilityProfiler.kt` içinde `1 ->` satırındaki 384'ü 480 yapın.

## Doğrulanmadı

Gerçek cihazda FPS, ısı ve pil; tam APK derlemesi.
