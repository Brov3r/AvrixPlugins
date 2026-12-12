[Главная](../wiki-language.md) > Документация

# 📄 Документация

Avrix API `1.6.0+` работает с 🧟 Project Zomboid `42.22+`, ⚡ Avrix Loader `2.6.0+` и ☕ JDK `25`.

### 🚀 Подключите Avrix API к плагину

1. Если плагина ещё нет, создайте точку входа `Plugin` по [документации Avrix Loader](https://github.com/Brov3r/Avrix/blob/main/wiki/wiki-language.md)
   и зарегистрируйте её в `src/main/resources/metadata.yml` (`schema: 2`).
   Добавьте `avrix-api` в существующий блок `dependencies`:

   ```yaml
   dependencies:
     avrix-api: ">=1.6.0"
   ```

2. Возьмите JAR из [релизов AvrixPlugins](https://github.com/Brov3r/AvrixPlugins/releases) или соберите его из корня
   репозитория командой `.\gradlew.bat :avrix-both:avrix-api:shadowJar`. JAR появится в `avrix-both/avrix-api/build/libs/`.
   Чтобы импортировать классы API в отдельном Gradle-проекте, положите этот JAR в `libs/` и добавьте зависимость
   в `build.gradle`:

   ```groovy
   dependencies {
       compileOnly files('libs/Avrix-API-1.6.0.jar')
   }
   ```

   Подставьте имя вашего JAR. Если плагин собирается как модуль AvrixPlugins, используйте
   `compileOnly project(':avrix-both:avrix-api')`.
3. Avrix API устанавливается отдельным плагином: положите его JAR и JAR вашего плагина в каталог `plugins/`
   клиента или выделенного сервера и запустите клиент или сервер через Avrix Loader.

---

### 📁 Куда смотреть

| Что нужно сделать | Раздел |
|:------------------|:-------|
| Отреагировать на подключение игрока или другое игровое событие | [🏃 Игровые события](wiki-events.md) |
| Отложить или повторять задачу, передать результат в игровой поток | [⏱️ Планировщик задач](wiki-scheduler.md) |
| Обмениваться сообщениями плагина между клиентом и сервером | [🌐 Сетевое API](wiki-network.md) |
| Найти игрока, отправить сообщение в чат сервера, работать с предметами и миром | [🧰 API утилит](wiki-utils.md) |
| Добавить виджет в оверлей клиента | [🖥️ UI API](wiki-ui.md) |
| Поставлять Lua-скрипты вместе с плагином | [📜 Lua-скрипты](wiki-lua.md) |
| Перевести сообщения плагина | [🌍 Локализация](wiki-localization.md) |
| Зарегистрировать команду для чата или консоли сервера | [💬 Команды](wiki-commands.md) |
| Ограничить действие по роли или праву | [🛡️ Роли и права](wiki-permissions.md) |
| Загружать и сохранять настройки плагина | [⚙️ Файлы конфигурации](wiki-config.md) |
