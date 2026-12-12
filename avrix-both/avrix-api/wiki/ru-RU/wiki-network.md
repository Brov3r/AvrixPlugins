[Главная](../wiki-language.md) > [Документация](wiki-main.md) > Сетевое API

# 🌐 Сетевое API

Avrix API 1.6.0 позволяет плагинам обмениваться именованными сообщениями через транспорт команд Project
Zomboid. Установите Avrix API и плагин, обрабатывающий сообщения, на обеих сторонах. Для сообщений плагина
используйте канал, для доступа к протоколу игры — [нативные пакеты](#-посмотреть-нативные-пакеты).

### 💬 Запросить состояние сервера с клиента

Используйте идентификатор плагина как имя канала. При инициализации плагина на выделенном сервере вызовите
`registerServer()`, а на клиенте — `registerClient(...)`. Вызывайте `requestStatus()` из действия клиента
после входа локального персонажа в мир. Сервер отправит ответ на соединение, с которого пришёл запрос.

```java
import com.avrix.api.network.NetworkChannel;
import com.avrix.api.network.NetworkManager;

import java.util.Map;
import java.util.function.Consumer;

public final class BoardStatus {
    private static final String MODULE = "notice-board";
    private static final NetworkChannel CHANNEL = NetworkManager.channel(MODULE);

    public static void registerServer() {
        CHANNEL.on("status-request", (context, payload) -> {
            if (context.isServer() && context.player() != null && context.connection() != null) {
                CHANNEL.sendToClient(context.connection(), "status-reply", Map.of("status", "online"));
            }
        });
    }

    public static void registerClient(Consumer<String> showStatus) {
        CHANNEL.on("status-reply", (context, payload) -> {
            if (context.isClient() && payload.get("status") instanceof String status) {
                showStatus.accept(status);
            }
        });
    }

    public static boolean requestStatus() {
        return CHANNEL.sendToServer("status-request", Map.of());
    }

    public static void unregister() {
        NetworkManager.unregister(MODULE);
    }
}
```

Вызовите `unregister()` при остановке плагина. Имена канала и команд чувствительны к регистру. Пробелы
по краям обрезаются, пустые имена отклоняются; максимальная длина — 64 и 128 единиц строки Java
соответственно. Получатель видит числа как `Double`. Вложенные карты, списки и массивы превращаются
в таблицы; значения `null` опускаются. Для проверки прав используйте `context.player()` и состояние сервера.

### 📣 Выбрать получателей на сервере

| Кому отправить | Вызов у `NetworkChannel` |
|:---------------|:-------------------------|
| Одному активному соединению | `sendToClient(connection, command, payload)` |
| Соединению игрока | `sendToPlayer(player, command, payload)` |
| Всем полностью подключённым клиентам | `broadcast(command, payload)` |
| Всем полностью подключённым, кроме отправителя | `broadcast(context.connection(), command, payload)` |
| Полностью подключённым клиентам в области выбранной точки | `broadcastRelative(command, x, y, payload)` |

В этих вызовах можно передать карту или массив байтов. Исключение из рассылки действует и для самого
соединения, и для всех соединений с таким же GUID. Передача `null` никого не исключает. Получателей
рассылки по координатам игра определяет по своим правилам сетевой видимости.

### 🔢 Отправить бинарный номер ревизии

Используйте отдельную команду для каждого формата. Добавьте отправку в серверный код доски объявлений,
а обработчик зарегистрируйте на клиенте. Клиент проверяет длину перед чтением `long` в порядке big-endian.

```java
import com.avrix.api.network.BinaryPacketWriter;
import com.avrix.api.network.NetworkChannel;
import com.avrix.api.network.NetworkManager;
import zombie.characters.IsoPlayer;

import java.util.function.LongConsumer;

public final class BoardRevision {
    private static final NetworkChannel CHANNEL = NetworkManager.channel("notice-board");

    public static boolean send(IsoPlayer player, long revision) {
        byte[] payload = new BinaryPacketWriter().putLong(revision).toByteArray();
        return CHANNEL.sendToPlayer(player, "revision", payload);
    }

    public static void registerClient(LongConsumer showRevision) {
        CHANNEL.onBinary("revision", (context, payload) -> {
            if (context.isClient() && payload.remaining() == Long.BYTES) {
                showRevision.accept(payload.getLong());
            }
        });
    }
}
```

Читайте поля в порядке записи и с тем же размером. Бинарная нагрузка ограничена **24 573 байтами**
(`NetworkManager.MAX_BINARY_PAYLOAD_BYTES`), потому что передаётся строкой Base64. У команды один
обработчик: если после `on` вызвать для неё `onBinary`, первый обработчик будет заменён.

### 📡 Посмотреть нативные пакеты

Зарегистрируйте такой [Java-обработчик событий](wiki-events.md) на клиенте, чтобы видеть в журнале размер
пакетов отключения `Kicked`, в том числе обработанных во время загрузки.

```java
import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.SubscribeEvent;
import com.avrix.api.network.NetworkSide;
import com.avrix.api.network.PacketReceivedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.network.PacketTypes;

public final class KickPacketLog {
    private static final Logger LOGGER = LoggerFactory.getLogger(KickPacketLog.class);

    @SubscribeEvent(AvrixEvents.PACKET_RECEIVED)
    private void onPacket(PacketReceivedEvent event) {
        if (event.side() == NetworkSide.CLIENT && event.type() == PacketTypes.PacketType.Kicked) {
            LOGGER.debug("Received Kicked packet ({} payload bytes)", event.payload().remaining());
        }
    }
}
```

`Avrix_PacketReceived` срабатывает на входе в обычные обработчики клиента и сервера, до проверок игры.
При загрузке клиента оно срабатывает только после успешной обработки. Запись, которую игра отложила
до обычной обработки, попадёт в событие при обычной обработке. Событие охватывает эти обработчики игры;
отдельные пути приёма в обход них и произвольные датаграммы оно не показывает.

У каждой подписки свой курсор в доступном только для чтения снимке. Повторный вызов `event.payload()`
в том же обработчике продолжает чтение с текущей позиции. Курсоры игры и других подписчиков не меняются.
`event.connection()` доступен на сервере; на клиенте он равен `null`.

Для отправки существующего пакета нужны правильная сторона и аргументы, которые принимает его `setData`.
Например, на работающем сервере `NetworkPackets.sendToConnection(connection, PacketTypes.PacketType.SyncClock)`
отправляет текущее серверное время. Этот пакет читает время из состояния игры и не принимает значений.

### 🩺 Разобраться, почему сообщение не ушло

- **Отправка вернула `false`:** проверьте сторону, локального игрока или получателя и запись журнала
  с именами модуля и команды. Рассылка без подходящих получателей также возвращает `false`.
- **Карта отклонена:** строковый ключ или значение, в том числе во вложенной таблице, вмещает
  **32 767 байт UTF‑8**. В 42.22.2 вся команда, включая оба имени, служебные поля таблиц и байт
  слота игрока при отправке с клиента, должна поместиться в **1 000 000 байт**. API не разбивает сообщения.
- **Отправка вернула `true`, но обработчик не вызван:** `true` — результат на стороне отправителя.
  Проверьте точные имена модуля и команды, формат зарегистрированного обработчика и загрузку
  плагинов с обеих сторон. Игра продолжает применять свои ограничения транспорта.
