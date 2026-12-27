<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/logo-dark.svg">
  <img src="docs/images/logo.svg" alt="Holdrow" width="340">
</picture>

**Binlerce kişinin saniyeler içinde aynı koltukları istediği satışlar için bilet sistemi. Hiçbir koltuk iki kez satılmaz, kimse biletini ya da parasını geri almadan ödeme yapmış olmaz.**

[English](README.md) | Türkçe

[![CI](https://github.com/ayberkaarda/Holdrow/actions/workflows/ci.yml/badge.svg)](https://github.com/ayberkaarda/Holdrow/actions/workflows/ci.yml)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)

<img src="docs/images/held.png" alt="Holdrow mağazası: 500 koltuklu bir salon, müşteri için birlikte tutulan üç koltuk ve ödeme için kalan süreyi gösteren geri sayım" width="900">

</div>

> **Ön sürüm.** Altı fazın tamamı bitti ve entegrasyon, hata, yük ve tarayıcı testleriyle doğrulandı. Henüz etiketli bir sürüm yok. Ayrıntı: [Proje durumu](#proje-durumu).

**Sorun.** Satış açılır ve binlerce kişi aynı koltuklar için aynı düğmeye basar. Bir koltuk iki kişiye verilmemeli. Üç arkadaş ya üç koltuğu birden ister ya da hiçbirini. Ödeme sağlayıcısı parayı alır ama yanıt vermez, bu arada koltukların süresi dolar ve servis yeniden başlar. Holdrow bunların hepsinde sözünü tutan bir arka uçtur. Denemek için bir mağazası da var.

**Göz atmaya değer:**

- **İnsanlar satın alırken öldürülüyor.** Her pull request'te bir test servisi altı kez `SIGKILL` ile sonlandırır, Redis, Kafka ve PostgreSQL'i durdurur, sonra parayı biletlerle ve salonla koltuk koltuk karşılaştırır ([rapor](docs/benchmarks.md#killing-the-service-while-people-buy)).
- **5.000 müşteri, 500 koltuk.** Her koşuda 500 koltuğun tamamı satıldı, hiçbiri iki kez satılmadı. Rapor, küçük tek bir makinenin nerede yavaş kaldığını ve bekleme odasının neyi değiştirdiğini de söylüyor ([rapor](docs/benchmarks.md)).
- **Koltuk tutmanın üç yolu, ölçülmüş olarak.** Satır kilitleri, koşullu güncelleme ve Redis aynı arayüzün arkasında. Varsayılanı sayılar belirledi, Redis sadeliğe yenildi ([karşılaştırma](docs/strategies.md)).
- **Yanıtı gelmeyen ödeme, başarısız ödeme değildir.** Her adım atılmadan önce kaydedilir ve sağlayıcı ne olduğunu söyleyene kadar yinelenir. O sırada koltuklar gitmişse para iade edilir ([ADR-0004](docs/adr/0004-checkout-is-a-stored-saga.md)).
- **Redis her an her şeyi unutabilir.** Ret yanıtlarını hızlandırır ve istekleri sayar, ama koltukları yalnızca PostgreSQL verir ([ADR-0002](docs/adr/0002-hold-strategies.md)).
- **Adil bir bekleme odası.** Her müşterinin tek bir yeri olur ve içeri giriş hızını organizatör belirler. Giriş izni yalnızca sırada bekleyen hesapta geçerlidir ([ADR-0007](docs/adr/0007-waiting-room.md)).
- **Tarayıcı erişim belirtecini hiç görmez.** Mağazanın, yalnızca sabit bir listedeki istekleri ileten kendi sunucusu vardır ([ADR-0008](docs/adr/0008-the-shop-has-its-own-server.md)).

## Demo

<img src="docs/images/demo.webp" alt="Mağazanın kaydı: dört koltuk seçiliyor, birini başkası alınca hiçbiri tutulmuyor, kalan üçü tutulup yavaş bir kartla ödeniyor ve biletler geliyor" width="900">

Kayıt, çalışan sisteme bağlı gerçek mağazayı gösteriyor. Ada dört koltuk seçerken başkası birini alıyor. Holdrow hiçbirini tutmuyor ve hangi koltuğun gittiğini söylüyor. Ada kalan üçünü tutuyor ve ödemesi üç saniye süren bir kartla ödüyor.

## Özellikler

- **Numaralı koltuklu salonlar.** Organizatörün gönderdiği koordinatlardan çizilir, her bölgenin kendi fiyatı vardır.
- **Koltuk tutma.** Birden çok koltuk ya birlikte tutulur ya da hiçbiri tutulmaz. Süre, arka planda temizlik yapılmış olsun olmasın zamanında biter.
- **Ödeme.** Sağlayıcı yavaş, sessiz ya da bozuk olabilir. İmzalı geri çağrılar iki kez, geç ya da yanlış sırayla gelebilir.
- **İptal.** Kapılar açılana kadar, paranın tamamı iade edilerek.
- **Bekleme odası.** Her etkinlik için sıra, tahmini süre ve beş dakika geçerli giriş izni.
- **Sınırlar.** Müşteri ve etkinlik başına bilet, adres ve müşteri başına istek.
- **Kafka'da olaylar.** Satın almanın her adımı veritabanından gönderilir, bu yüzden hiçbiri kaybolmaz.
- **Mağaza.** Fareyle, parmakla ya da klavyeyle kullanılır. Yenilendiğinde o anda neyin doğru olduğunu servise sorar.
- **Metrikler, izler ve bir pano.** Kimin bilet ya da para beklediğini gösterir.

Kapsam dışı: gerçek ödeme, bilet basma ya da okutma, yeniden satış ve numarasız yerler.

## Mimari

```mermaid
flowchart LR
  B["Tarayıcı"]
  WEB["Mağaza<br/>Next.js, belirteci saklar"]
  subgraph Service["Holdrow (Spring Boot, istenen sayıda örnek)"]
    API["HTTP API<br/>sınırlar, bekleme odası"]
    HOLD["Koltuk tutma<br/>üç strateji"]
    SAGA["Ödeme<br/>kayıtlı adımlar, kirası süreli işçiler"]
  end
  PG[("PostgreSQL<br/>koltuklar, tutmalar, satın almalar,<br/>sıra, adımlar")]
  R[("Redis<br/>ön kayıtlar, sayaçlar")]
  K[("Kafka<br/>satın alma adımları")]
  P["Sandbox<br/>kimlik ve ödeme sağlayıcısı"]
  OBS["Prometheus / Tempo / Grafana"]

  B --> WEB --> API
  API --> HOLD --> PG
  API --> SAGA --> PG
  API -. "olmayabilir" .-> R
  SAGA -- "öde, durdur, iade et" --> P
  P -- "imzalı geri çağrılar" --> API
  PG -- "sırayla" --> K
  Service -.-> OBS
```

**Kritik yol: sağlayıcı parayı aldı ama yanıtı kimse duymadı**

```mermaid
sequenceDiagram
  participant C as Müşteri
  participant S1 as Örnek 1
  participant DB as PostgreSQL
  participant M as Ödeme sağlayıcısı
  participant S2 as Örnek 2
  C->>S1: tutulan koltukları öde
  S1->>DB: satın alma PAYING, koltuklar tutulu kalır
  S1-->>C: 202, işlem sürüyor
  S1->>M: 7f3 numaralı satın alma için 216 avro al
  Note over S1: yanıt gelmeden öldürülür
  Note over DB: örnek 1'in kirası biter
  S2->>DB: hangi satın almaların adımı bekliyor?
  S2->>M: 7f3 numaralı satın alma için 216 avro al
  M-->>S2: zaten alındı, bir kez
  alt koltuklar hâlâ müşterinin ya da boş
    S2->>DB: koltuklar satıldı, biletler, CONFIRMED
  else birini başkası almış
    S2->>DB: REFUNDING
    S2->>M: parayı geri ver
  end
```

Veri modeli, diğer akışlar ve ters gidebilecekler [docs/architecture.md](docs/architecture.md) dosyasında, kararların gerekçeleri [docs/adr/](docs/adr/) klasöründe. Belgeler İngilizcedir.

## Garantiler

| Söz | Neden tutulur |
|---|---|
| Hiçbir koltuk iki kez satılmaz | Bir etkinliğin her koltuğu, en fazla bir tutmayı gösteren tek bir satırdır. Süresi dolmamış bir tutmadan koltuk alınmasını tetikleyici reddeder ([ADR-0001](docs/adr/0001-one-row-for-each-seat.md)) |
| Ya bütün koltuklar ya hiçbiri | Hangi strateji kullanılırsa kullanılsın tek işlemde el değiştirirler ([ADR-0002](docs/adr/0002-hold-strategies.md)) |
| Tutma süresi zamanında biter | Her sorgu bitiş anını veritabanının saatiyle karşılaştırır. Temizlik bunu yalnızca görünür kılar |
| Kimse biletsiz ya da iadesiz ödeme yapmış olmaz | Adımlar önce kaydedilir ve sağlayıcı yanıt verene kadar aynı ödeme numarasıyla yinelenir ([ADR-0004](docs/adr/0004-checkout-is-a-stored-saga.md)) |
| Satın almanın her adımı Kafka'ya sırayla ulaşır | Aynı işlemde yazılır ve oradan gönderilir. İki kez gelebilir ([ADR-0005](docs/adr/0005-purchase-steps-are-published.md)) |
| Redis ya da Kafka olmadan da satış sürer | Redis'e yalnızca danışılır, ona muhtaç olunmaz. Kafka'nın kaçırdıkları veritabanında bekler |

Bu sözler, servis yeniden başlatıldığı ve sağlayıcı bir gün yanıt verip yanıtına sadık kaldığı sürece geçerlidir.

## Ekran görüntüleri

Örnek veriyle çalışan sistemden, görünmez bir tarayıcıyla alındı.

### Gösteriler

![Satıştaki iki gösteri, birinde bekleme odası var](docs/images/shows.png)

### Koltuk seçimi

![Seçimden önce salon: boş, tutulan ve satılmış koltuklar](docs/images/seats.png)

![G sırasında seçilmiş ama henüz tutulmamış üç koltuk](docs/images/chosen.png)

### Başkası daha hızlıydı

Koltukların hiçbiri tutulmaz, gidenin adı söylenir.

![Başkası G sırası 14 numarayı aldığı için hiçbir koltuk tutulmadı](docs/images/refused.png)

### Koltukları bırakma

![Üç koltuk bırakılmadan önceki onay penceresi](docs/images/release-dialog.png)

### Ödeme

Gerçek para hareket etmez. Her test kartı olabilecek bir durumu gösterir.

![Beş test kartı ve kalan süreyle ödeme sayfası](docs/images/checkout.png)

Reddedilen kart koltukları kaybettirmez.

![Kart reddedildi, koltuklar hâlâ tutuluyor](docs/images/declined.png)

![Koltuklar sizin: üç bilet](docs/images/confirmed.png)

### Biletler

![Üç koltukluk bir satın almayla biletlerim sayfası](docs/images/tickets.png)

![Üç bilet iptal edilmeden önceki onay penceresi](docs/images/cancel-dialog.png)

![İptalden sonra para geri geldi](docs/images/refunded.png)

### Bekleme odası

![Sıraya girme sayfası: her dakika 40 kişi giriyor](docs/images/join.png)

Her nokta bir kişi, her sütun bir dakika.

![Sırada 129. kişi, yaklaşık üç dakika sonra](docs/images/line.png)

![Sıra sizde: koltuk tutmak için beş dakika](docs/images/turn.png)

### Giriş

![Herhangi bir ad isteyen giriş sayfası](docs/images/sign-in.png)

### Telefon

Önce bütün salon, sonra seçmek için yakından.

<p>
  <img src="docs/images/hall-phone.png" alt="Telefonda bütün salon ve seçilebilecek dört bölge" width="270">
  <img src="docs/images/near-phone.png" alt="Yakından: numaralı koltuklar ve küçük harita" width="270">
  <img src="docs/images/held-phone.png" alt="Telefonda tutulan iki koltuk" width="270">
</p>
<p>
  <img src="docs/images/line-phone.png" alt="Telefonda bekleme odası" width="270">
  <img src="docs/images/leave-dialog-phone.png" alt="Sıradan çıkmadan önceki onay" width="270">
</p>

## Modüller

| Modül | İçerik |
|---|---|
| `domain` | Satış aralıkları, koltuk seçimleri, hız ve sınırlar, ödeme sağlayıcısının yanıtından ne çıktığı. Yalnızca JDK'ya bağlıdır |
| `server` | Servis: HTTP, SQL, stratejiler, ödeme, bekleme odaları. Testler paketler arasında döngü olmadığını denetler |
| `sandbox` | Holdrow'un parçası olmayan şirketleri canlandırır: kimlik ve ödeme sağlayıcısı. Canlı ortamda gerekmez |
| `web` | Mağaza. API tipleri [docs/openapi.json](docs/openapi.json) dosyasından üretilir, dosyanın güncelliğini bir test denetler |

## Teknolojiler

| Alan | Seçim |
|---|---|
| Dil | Java 25, TypeScript |
| Servis | Spring Boot 4.2, Spring Security, Resilience4j, `JdbcClient` ile açık SQL |
| Veri | PostgreSQL 18, Flyway, Redis 8, Kafka 4 |
| Mağaza | Next.js 16, React 19, sade CSS |
| Gözlemlenebilirlik | Micrometer, OpenTelemetry, Grafana |
| Testler | JUnit, jqwik, Testcontainers, ArchUnit, Vitest, Playwright, k6 |

## Hızlı başlangıç

**Gereksinim:** Docker ve Docker Compose.

```sh
git clone https://github.com/ayberkaarda/Holdrow.git
cd Holdrow
docker compose up --build --wait
```

http://localhost:3000 adresini açın ve herhangi bir adla girin. "Tevren" doğrudan koltuklara gider, "Tevren, second night" gösterisinin bekleme odası vardır. API http://localhost:8080 adresinde, belgeleri http://localhost:8080/docs adresindedir.

Aynısı API ile:

```sh
JSON="Content-Type: application/json"
token() { curl -s localhost:8070/tokens -H "$JSON" -d "{\"subject\":\"$1\"}" | sed 's/.*"accessToken":"\([^"]*\)".*/\1/'; }
ANNA="Authorization: Bearer $(token anna)"
BEN="Authorization: Bearer $(token ben)"
EVENT=$(curl -s localhost:8080/v1/events | sed 's/.*"items":\[{"id":"\([^"]*\)".*/\1/')

curl -s localhost:8080/v1/events/$EVENT/holds -H "$ANNA" -H "$JSON" -d '{"seats": ["G12", "G13"]}'
curl -s localhost:8080/v1/events/$EVENT/holds -H "$BEN" -H "$JSON" -d '{"seats": ["G13", "G14"]}'
```

Anna iki koltuğu da sekiz dakikalığına tutar. Ben hiçbirini alamaz ve nedenini öğrenir (kısaltıldı):

```json
{"status": 409, "code": "seats_taken", "seats": ["G13"]}
```

Anna `POST /v1/holds/{hold}/purchase` ve `{"paymentMethod": "card_ok"}` ile öder. Yanıt `202` olur, biletler biraz sonra `GET /v1/purchases/{purchase}` yanıtında yer alır. Diğer kartlar reddedilir, yavaştır, geç yanıt verir ya da bozuktur: [PaymentProvider](sandbox/src/main/java/dev/holdrow/sandbox/PaymentProvider.java).

`docker compose down -v` her şeyi durdurur ve verileri siler.

## Gözlemlenebilirlik

```sh
HOLDROW_TELEMETRY=true docker compose --profile observability up --build --wait
```

http://localhost:3001 adresindeki Grafana'da Holdrow adlı bir pano vardır: koltuk tutma denemeleri, durumlarına göre satın almalar, bitmemiş en yavaş satın alma, reddedilen ve başarısız istekler. Ödeme sağlayıcısıyla atılan her adım, satın almanın numarasını taşıyan bir izdir.

<img src="docs/images/grafana.png" alt="Hafif yük altında Grafana panosu: saniyede tutulan koltuk, gecikme, durumlarına göre satın almalar, adım bekleyen satın almalar, ödeme sağlayıcısıyla bir adımın süresi" width="900">

Ayarlar, metrikler ve bir şey ters gittiğinde yapılacaklar: [docs/operations.md](docs/operations.md).

## Ölçümler

5.000 müşteri 500 koltuk istiyor. On saniye içinde geliyor, koltuk seçiyor, ödüyor ve biletlerini bekliyorlar. Müşteriler, servis ve bütün veritabanları dört işlemcili tek bir GitHub makinesini paylaştı. İkişer koşu:

| | Bekleme odası olmadan | Dakikada 3.000 kişi alan bekleme odasıyla |
|---|---:|---:|
| Satılan koltuk / geçerli bilet | 500 / 500 | 500 / 500 |
| Koltuk tutma denemesi | 4.752 ve 5.648 | 1.528 ve 1.485 |
| `503 busy` ile reddedilen | 262 ve 142 | 152 ve 3 |
| Koltuk tutma, p95 | 2,7 sn ve 1,3 sn | 5,6 sn ve 2,2 sn |
| Salona bakmaktan biletlere, p50 | 13,8 sn ve 9,5 sn | 7,1 sn ve 4,5 sn |

Süreler, aşırı yüklenmiş küçük bir makinenin nasıl davrandığını gösterir, servisin ne kadar hızlı olabileceğini değil. Bekleme odalı sütunda sırada geçen süre yoktur. Yöntem, diğer sayılar, stratejilerin karşılaştırması ve hata deneyi: [docs/benchmarks.md](docs/benchmarks.md) ve [docs/strategies.md](docs/strategies.md).

## Testleri çalıştırma

```sh
./gradlew build                        # servis: biçim, statik analiz, bütün testler; JDK 25 ve Docker ister
cd web && pnpm install
pnpm lint && pnpm test && pnpm build   # mağaza
SHOP=http://localhost:3000 API=http://localhost:8080 SANDBOX=http://localhost:8070 pnpm e2e   # çalışan sistemde mağaza
```

`scripts/smoke.sh` çalışan bir sistemi dışarıdan denetler, `load/failures.sh` insanlar satın alırken sistemi öldürür, `load/rush.sh` 5.000 müşteri gönderir.

## CI

Her pull request şu işlerden geçmek zorundadır:

| İş | Denetlenen |
|---|---|
| `build` | Uyarıları hata sayan Error Prone, biçim, gerçek PostgreSQL, Redis ve Kafka ile birim, özellik ve entegrasyon testleri |
| `web` | Tipler, lint, biçim, birim testleri, üretim derlemesi |
| `stack` | Compose sistemi dışarıdan: duman testi, Kafka'daki olaylar, masaüstü ve telefonda erişilebilirlik denetimli tarayıcı testleri |
| `failures` | İnsanlar satın alırken servis öldürülür, çevresindekiler durdurulur, sonra para, biletler ve koltuklar karşılaştırılır |
| `dependencies` | İki derlemenin kilitli bağımlılıklarındaki bilinen açıklar |

5.000 kişilik koşu ve stratejilerin karşılaştırması, ölçtükleri bir şey değiştiğinde çalışır.

## Güvenlik notları

- `docker-compose.yml` içindeki parolalar ve gizli anahtarlar örnektir. Başka hiçbir yerde kullanmayın.
- Sandbox isteyen herkese, organizatör olarak da belirteç verir. Gerçek verinin yanında asla çalıştırmayın. Servis, açık anahtar kümesi olan her sağlayıcıyı kabul eder ([ADR-0003](docs/adr/0003-identities-come-from-outside.md)).
- Servisin veritabanı rolü hiçbir şeyi silemez, fiyatları, salonları ve bir tutmanın bitişini değiştiremez. Göçler ayrı bir süreçte, başka bir rolle çalışır.
- Compose portları yalnızca yerel adreste açar. Servis, özel ağlardan gelen `X-Forwarded-For` başlığına inanır. Bu yüzden ona mağazayı ya da bu başlığı kendisi yazan bir vekil sunucuyu atlayarak ulaşılamamalıdır.

## Proje durumu

| Faz | Kapsam | Durum |
|---|---|---|
| 1 | Salonlar, etkinlikler, koltuklar ve tutmalar | Tamamlandı |
| 2 | Ödeme akışı, ödeme sağlayıcısı, olaylar | Tamamlandı |
| 3 | Üç tutma stratejisi ve karşılaştırması | Tamamlandı |
| 4 | Sınırlar ve bekleme odası | Tamamlandı |
| 5 | Gözlemlenebilirlik, hata deneyleri, yük testleri | Tamamlandı |
| 6 | Mağaza | Tamamlandı |

### Bilinen sınırlar

- Bekleme odası içeride kaç kişi olduğunu değil, dakikada kaç kişinin girdiğini sınırlar.
- Birden çok hesabı olan biri sırada birden çok yer ve birden çok bilet hakkı alır.
- Redis stratejisinde yeni bırakılmış bir koltuk en fazla üç saniye reddedilebilir.
- Sağlayıcı yanıt vermediği sürece satın alma, gerekirse saatlerce açık kalır. Koltuklar tutma süresi bitince yeniden boşalır, ama müşteri sağlayıcı yanıt verene kadar o gösteride başka koltuk tutamaz.
- Sağlayıcının ödeme listesini her gün satın almalarla karşılaştıran bir şey yoktur, ters ibrazlar da ele alınmaz.
- API salonun saat dilimini bilmez. Mağazada hepsi için tek bir ayar vardır.
- Mağaza yalnızca Chromium'da ve gerçek telefon yerine benzetilmiş dokunuşla denendi.

## Proje yapısı

```
domain/       çerçeveden bağımsız kurallar
server/       servis, göçleri ve testleri
sandbox/      demo ve testler için kimlik ve ödeme sağlayıcısı
web/          mağaza
deploy/       Grafana panosu
load/         k6 senaryoları ve hata deneyi
scripts/      örnek veri ve duman testi
docs/         mimari, işletim, ölçümler, kararlar
```

## Belgeler

| Belge | İçerik |
|---|---|
| [docs/architecture.md](docs/architecture.md) | Veri modeli, tutma, ödeme, bekleme, ters gidebilecekler |
| [docs/operations.md](docs/operations.md) | Portlar, ayarlar, metrikler ve bir şey ters gittiğinde yapılacaklar |
| [docs/benchmarks.md](docs/benchmarks.md) | 5.000 kişilik koşu ve hata deneyi: yöntem, sayılar ve onları sınırlayanlar |
| [docs/strategies.md](docs/strategies.md) | Üç tutma stratejisinin karşılaştırması |
| [web/README.md](web/README.md) | Mağazanın ayarları ve komutları |
| [docs/adr/](docs/adr/) | Karar kayıtları |

## Katkı

Sorun bildirimlerine ve pull request'lere açığız. Önce yukarıdaki testleri çalıştırın. API değişikliği yeni bir `docs/openapi.json` ve `web` içinde `pnpm api` ister, eksikse bir test söyler. `main` dalındaki göçler asla değiştirilmez.

## Lisans

[MIT Lisansı](LICENSE) ile yayımlanır.
