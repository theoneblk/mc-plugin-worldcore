# WorldCore

> [!WARNING]
> **AI-generated content.** This repository is comprised of AI-generated content, including its code,
> tests, documentation and configuration. Review it yourself before relying on it.

WorldCore is a Paper plugin that gives each base region of a world a stable identity, and gives
other plugins a shared place to keep properties against worlds and regions. The API version is
1.0.0-SNAPSHOT.

## What this version does

- Divides each world into regions. Each region is a Voronoi cell around a jittered point, 512 blocks
  across by default. The region size is stored with the world the first time WorldCore sees it, so
  later changes do not resize it.
- Creates a base region the first time a chunk inside it loads. Each region gets a random UUID, a
  generated name, the type `worldcore:<group>` (for example `worldcore:forest`), and the owner
  `worldcore`. The group is the most common one across the region, taken from the world's biome generator
  without loading chunks. Other plugins read it with `BiomeGroup.ofType(region.type())`, so they
  agree with WorldCore, and classify a single biome with `BiomeGroup.of(biomeKey)`.
- Finds the region at a block position, or by UUID or name.
- Stores properties on worlds and regions. Each plugin writes to its own namespace, and a value is
  a string or a finite double. Every write records the time it changed the value.
- Saves changes in the background about every five seconds, and saves what is left when the server
  stops.
- Keeps all data in an H2 database inside the plugin folder.
- Keeps conditions (a value per region, set by a plugin) and tags (labels per region, set by an
  administrator).
- Answers location queries that plugins register, such as "the value of a key at this block".
- Records history events for worlds and regions, and reads the last 20 for a region.
- Keeps overlays: 3D boxes laid on top of the base regions, such as settlements. Settlements stand around
  generated structures or come from plugins, and everywhere else is Wilderness. `SettlementChangeEvent`
  announces settlement changes.
- Tracks the regions and overlays each player is in, checking every online player once a second. It
  publishes `PlayerRegionChangeEvent` when that changes, and shows an entry message on the shared
  action bar when a player arrives in a settlement or the Wilderness.
- Lets administrators see the saving status and list, and purge, the data of plugins that are no
  longer installed.

## Commands

Alias: `/wc`.

| Command | Who | Shows |
| --- | --- | --- |
| `/worldcore region here` | Players | The region at your block, its properties, then its world's properties. Each overlay at your block follows, with its name, type, owner, id and properties. |
| `/worldcore region info <name or uuid>` | Anyone with the permission | A region or overlay by UUID, or by name ignoring case. A name is looked up in your world; the console looks in every active world, and each match shows its world name. If several match, each is shown. |
| `/worldcore region list [page]` | Anyone with the permission | Base regions of your world, sorted by name, 10 per page. The console uses the first active world. |
| `/worldcore region history <name or uuid>` | Anyone with the permission | The last 20 events of a region or overlay, newest first, with the date and time (server time zone), type and detail. If several regions or overlays have the name, the command lists their ids instead, and you use one of them. The read runs on a storage thread, so the server does not wait for it. |
| `/worldcore status` | Admins | Whether saving works or the last saving error, the number of unsaved changes, each active world with its base region count, and each namespace as active or orphaned. |
| `/worldcore namespace list` | Admins | Every namespace WorldCore knows, as active (held by an enabled plugin) or orphaned (everything else). |
| `/worldcore namespace purge <namespace>` | Admins | Deletes an orphaned namespace's properties, conditions, overlays and history. See below. |
| `/worldcore notices <on\|off>` | Players with the permission | Turns entry messages, and news from the other plugins, on or off for you. |
| `/worldcore region rename <region> <new name>` | Admins | Renames a base region or an overlay. See [Editing regions](#editing-regions). |
| `/worldcore region retype <region> <namespace:name>` | Admins | Changes the type of a base region. Overlays are refused. |
| `/worldcore region tag <region> <add\|remove> <namespace:name>` | Admins | Adds or removes a tag on a base region or an overlay. Says so if nothing changed. |
| `/worldcore region merge <survivor> <merged>` | Admins | Merges a base region into another that touches it. Repeat within 30 seconds to confirm. See [Editing regions](#editing-regions). |
| `/worldcore pos1` and `/worldcore pos2` | Admins | Sets the position you stand on as the first or second corner of a box. Both must be in the same world. Forgotten when you quit. |
| `/worldcore overlay create <name> <namespace:name type>` | Admins | Creates an overlay from your two positions, owned by `worldcore:admin`, with priority 0. The type `worldcore:settlement` is refused. |
| `/worldcore overlay delete <overlay>` | Admins | Deletes an overlay that is not a settlement. |
| `/worldcore settlement list [page]` | Admins | Settlements of every active world: name, owner, structure, world and id, 10 per page. |
| `/worldcore settlement rename <settlement> <new name>` | Admins | Renames a settlement. |
| `/worldcore settlement delete <settlement>` | Admins | Deletes a settlement. Repeat within 30 seconds to confirm. |
| `/worldcore backup` | Admins | Backs up WorldCore and the plugins that store data with it, and shows the folder. See [Storage and backup](#storage-and-backup). |

Tab completion offers the subcommands, the words of region names for `info` and `history`, and
only what the sender may use. For `namespace purge` it offers only orphaned namespaces.

### Purging a namespace

`namespace purge` refuses an active namespace and an unknown one. `worldcore` can never be listed as
orphaned and can never be purged.

The first call says what would be deleted: the number of properties, conditions and overlays, and its history.
Nothing is deleted yet. The same sender must repeat the command within 30 seconds to confirm. The
purge checks again that the namespace is still orphaned at that moment.

The success message is shown only after the deletion is saved. A failure shows its cause, and the
saving error also appears in `/worldcore status`.

The purge also deletes each overlay the namespace owns, with its properties, conditions and tags. Its
history is kept, as with any region. Each settlement removed this way fires `SettlementChangeEvent`.

A namespace is listed if a plugin holds it, or if stored properties, conditions, overlays or history use it.
Tags do not count, because administrators set them, and a purge does not remove tags.

## Editing regions

`<region>` is a UUID or a name. A name that contains spaces must be in double quotes, for example
`"Old Camp" New Camp`. An unquoted name is accepted only if it is one word. If a name matches several
regions, their ids are listed and nothing is changed. The id of a merged region means the region it was
merged into.

- `rename` keeps base region names unique in a world, ignoring case. Overlay names need not be unique.
  A name must not be blank and must be at most 255 characters.
- `retype` changes the type of a base region only, such as `worldcore:forest` to `worldcore:plains`.
- `tag add|remove` works on base regions and overlays. Tags are labels set by administrators.
- `merge <survivor> <merged>` joins two base regions of the same world whose cells touch. The survivor
  keeps its own properties and conditions. The merged region's properties and conditions are deleted, its
  tags are added to the survivor, and its history keeps its own id, so `region history` of the survivor
  shows both. The merged region's id then resolves to the survivor. Merging cannot be undone, so the
  command must be repeated within 30 seconds. Two regions that are already merged, or the same region
  twice, are refused.

Overlays and settlements can be renamed, retagged and changed by an administrator. When the owner of an
overlay is a plugin namespace, the reply says that the plugin may change it back. A plugin can revert
its own settlements, since the owner stays the plugin's namespace.

## Overlays and settlements

An overlay is a named box of blocks in a world, with a type, an owner and a priority. A settlement is an
overlay of type `worldcore:settlement`. Base regions keep their cells and are never overlays.

- Lookups are `overlays(world, x, y, z)`, `settlement(world, x, y, z)` and `settlements()`. They return
  overlays in this order: higher priority first, then smaller volume, then earlier creation, then id.
- An overlay is found only while its owner is active. `worldcore` and `worldcore:admin` are always
  active. A plugin namespace is active only while an enabled plugin holds it. `region(id)` finds an
  overlay whatever its owner.
- A plugin saves its own settlements with `saveSettlement`. `SettlementChangeEvent` is called after each change is visible to lookups.
- A settlement box may span at most 256 chunks in x and in z. Overlay names need not be unique.
- Administrators make overlays, but not settlements, from two positions. Set them with `/worldcore pos1` and
  `/worldcore pos2`, then run `overlay create`.
- Generated structures are turned into settlements automatically when their chunks load (see
  [Configuration](#configuration)). A structure that overlaps a plugin's settlement, or a settlement at least
  as large, is skipped. One larger than those it overlaps gets a higher priority, so it wins where they meet.
  Deleting such a settlement keeps its structure from being settled again.
- `settlementType(settlement)` tells what a settlement is, whichever plugin made it: `VILLAGE`, `LANDMARK` (a
  generated structure nobody lives in), `PLAYER_CLAIM` or `CUSTOM`. A plugin gives its settlements a type in
  `SettlementSpec`; without one they are `CUSTOM`. Check the type rather than the owner, so that your plugin
  need not know which others are installed.
- `landowner(settlement)` gives the player whose land it is, if its plugin set one in `SettlementSpec`.
  `Region.owner()` is the plugin that made it.
- `property(settlement.id(), WorldCore.STRUCTURE)` gives the generated structure a settlement stands around,
  such as `minecraft:village_plains`. A plugin's settlement has none. One from before version 1.2 gets its
  structure when its structure's chunk next loads.
- Everywhere outside a settlement is the Wilderness: `settlement(world, x, y, z)` is empty there, and
  `placeName` gives `WorldCore.WILDERNESS`. Base regions still cover it, with their properties, conditions and
  tags, but players see their names only in the `region` commands.
- Version 1.2 deletes the settlements that administrators drew with earlier versions, with their properties,
  conditions and tags. The database from before is kept; see [Storage and backup](#storage-and-backup).

## Entry messages

When a player enters a settlement or another overlay, WorldCore shows its name on the action bar. When they
leave a settlement, or join outside one, it shows `Wilderness`. Crossing from one base region into another
shows the settlement's name or `Wilderness` only if a plugin adds a line for that region. The name is followed by the
lines other plugins register with `registerFragment`, in key order, separated by ` · `. A fragment
that returns null is left out. A fragment that throws is left out, and its failure is logged once
per key.

The base region and an overlay region use separate action bar lines, so one does not replace the
other. A player does not see the same region again until the cooldown has passed. Players who turn
entry messages off see nothing, and a skipped message does not start the cooldown.

`/worldcore notices off` also hides the news that other plugins publish. News still reaches the players it
is about, and answers to a player's own actions are always shown.

## Permissions

| Node | Default | Covers |
| --- | --- | --- |
| `worldcore.region.view` | true | `region here`, `region info`, `region list`, `region history`, and their tab completion. |
| `worldcore.admin` | op | `status`, `namespace`, `backup`, the region edits (`region rename`, `retype`, `tag`, `merge`), `pos1`, `pos2`, `overlay`, `settlement`, and their tab completion. |
| `worldcore.notices` | true | Receiving entry messages and news, and `notices on|off`. |

## Configuration

`plugins/WorldCore/config.yml`:

```yaml
ignored-worlds: []
entry-message-cooldown-seconds: 300
settlements:
  structures:
    - minecraft:village_plains
    # and the other structures listed below
  margin: 8
history-retention-days:
  # example:door_opened: 30
```

A file that is not valid YAML, or a value of the wrong type, is an error: WorldCore logs what is wrong and
does not start, and neither do the plugins that need it. An unknown setting is only warned about.

`ignored-worlds` lists world names that WorldCore does not register. WorldCore creates no regions in
those worlds. The file is read when the plugin starts.

`entry-message-cooldown-seconds` is how long a player waits before the entry message for the same
region shows again. Each player has their own cooldown for each region. `0` shows the message every
time. A negative number is treated as `0`, and a warning is logged.

`settlements.structures` lists the generated structures that become settlements. An entry without a
namespace means `minecraft`. A structure that the server does not know never matches, and is
warned about once at startup unless it is one of the defaults. An empty list turns discovery off. WorldCore checks a few chunks at a time,
as they load, so a structure is settled when a player is near it. By default these are the villages, pillager
outposts, mansions, desert and jungle temples, igloos, swamp huts, the ruined portals of the Overworld,
shipwrecks, ocean ruins, ocean monuments and, from Minecraft 26.3, abandoned camps. A `config.yml` from an earlier version still lists only villages;
add the others from the default file to settle them too.

`settlements.margin` is the number of blocks added on every side of a structure's box, from 0 to 64. Any
other value gives 8 with a warning.

`history-retention-days` sets how many days of history each event type is kept, by the type's full name.
A type that is not listed is kept forever. `0` means the type is not stored at all. A negative number, a
value that is not a whole number, or a type that is not `namespace:name` is ignored with a warning. Old
rows are deleted at startup and every 24 hours. Only listed types are ever deleted.

## Storage and backup

Data is in `plugins/WorldCore/data/worldcore.mv.db`. A new version of
WorldCore upgrades it at startup if its tables changed, and first keeps the old file beside it as
`worldcore-before-upgrade-<time>.mv.db`. If the upgrade fails, the database is left as it was and WorldCore
does not start; the log says why. Delete the old file when you no longer need it.

An older version refuses a database that a newer one upgraded. To go back, stop the server, install the older
version and copy the kept file over `worldcore.mv.db`. Everything saved since the upgrade is lost.

`/worldcore backup` works while the server runs. It covers WorldCore and every enabled plugin that adds
its database, because the plugins refer to WorldCore's regions and settlements. Each saves its pending
changes first, within a few ticks of the others. The result is one new folder,
`plugins/WorldCore/backups/<time>`, with one zip for each plugin. If one plugin fails, the command says
which and why, and no folder is kept. Only one backup runs at a time. A folder that ends in `.partial` is
from a backup that a stop or crash interrupted; delete it.

To restore, stop the server, unzip the files, and copy each database over the one in use. Restore all of
them from the same folder:

| Zip | Goes to, in `plugins` |
| --- | --- |
| `WorldCore.zip` | `WorldCore/data/worldcore.mv.db` |
| `<Plugin>.zip`, one for each other plugin | `<Plugin>/data/<plugin>.mv.db`, with the file name in lower case |

The backup has no config files and no worlds. To copy those too, or to back up with the server stopped,
copy the whole `plugins` folder and the worlds. Copying while the server runs can capture a save that has
not finished.

## Using WorldCore from another plugin

1. Add WorldCore to `depend` in `plugin.yml`.

2. Add the API as a compile-only dependency. The version is `1.0.0-SNAPSHOT` for now. Build the plugin again after
   updating WorldCore: while the version stays the same, `connect` can't tell an older WorldCore from a newer one. The artifact is in the
   Forgejo package registry:

   ```kotlin
   repositories {
       maven("https://<forgejo-host>/api/packages/<owner>/maven")
   }

   dependencies {
       compileOnly("dev.example.worldcore:worldcore-api:1.0.0-26.1-SNAPSHOT") // the Paper version you build for
   }
   ```

3. Connect first in `onEnable`. `connect` throws if WorldCore did not start or its API version does
   not fit. Always pass `ApiVersion.CURRENT`: it is compiled into your jar as the version you built
   against. `connectOrDisable` logs a refusal and disables your plugin. Claim your namespace inside one
   too, since that can also be refused:

   ```java
   WorldCore core = WorldCore.connectOrDisable(this, () -> WorldCore.connect(this, ApiVersion.CURRENT));
   if (core == null) {
       return; // refused; the reason is logged and the plugin is disabled
   }
   ```

4. Claim a namespace. The namespace is your plugin name in lower case. Property keys in it look
   like `<plugin>:<name>`. The name `worldcore` is reserved, and claiming fails if another enabled
   plugin holds the namespace:

   ```java
   Namespace ns = core.claim(this);
   PropertyKey<Double> level = new PropertyKey<>(new Key(ns.name(), "level"), Double.class);
   ns.setProperty(regionId, level, 3.5);
   Optional<Stamped<Double>> value = core.property(regionId, level);
   ```

5. Read regions with `baseRegion(world, x, z)`, `baseRegions(world)` and `region(id)`. Read the
   regions a player is in by listening to `PlayerRegionChangeEvent`, which is called on the main
   thread when the set of regions changes.

6. Show text on the shared action bar with `actionBar()` instead of `Player#sendActionBar`, so that
   plugins do not overwrite each other. Use `show` for a short message and `setLine` for a line that
   lasts. Use `sidebar()` instead of a scoreboard of your own: each plugin sets a section, and WorldCore
   shows them together. Setting a section without lines removes it. Above the sections, it shows the current settlement or `Wilderness`,
   updated once a second. A plugin that provides a temperature shows it in its own section.

7. Add conditions with `replaceConditions`, read the conditions of a region with `conditions(region)`
   and the tags of a region with `tags(region)`. `regionsWithTag(tag)` lists every place with a tag. Register a location query with `registerQuery`: under a key of your own, or under
   `WorldCore.TEMPERATURE`, which one plugin at a time may provide. Also
   register an entry message line with `registerFragment`. Record history with `record`, and read it
   with `history(target, limit)`.

8. Keep your own data in a `Database`. WorldCore brings H2, so your plugin needs no `libraries`:

   ```java
   Path file = Database.fileFor(this); // plugins/MyPlugin/data/myplugin, where backups are restored to
   Database database = Database.open(file, List.of(
           "CREATE TABLE IF NOT EXISTS visit (player UUID PRIMARY KEY, times INT NOT NULL)"));
   database.inTransaction(connection -> // stored completely or not at all
           database.batch("MERGE INTO visit KEY (player) VALUES (?, ?)", visits.entrySet(),
                   visit -> new Object[] {visit.getKey(), visit.getValue()}));
   database.query("SELECT player, times FROM visit",
           row -> visits.put(row.getObject(1, UUID.class), row.getInt(2)));
   ```

   `update` runs a single statement. All three fill in the question marks from the values you give.

   `open` and `backUpTo` throw a `StorageException`; your own SQL throws `SQLException`. The file belongs
   to your plugin: close it in `onDisable`. Never change a
   statement you have released, because files made with it would be refused. To change your tables, pass
   upgrades, oldest first, and only ever add to the end:

   ```java
   Database database = Database.open(file, TABLES, List.of(
           List.of("ALTER TABLE visit ADD COLUMN last_seen BIGINT DEFAULT 0 NOT NULL"))); // your version 1.1
   ```

   An old file gets the upgrades it is missing, all or none, and a copy of it is kept beside it.

9. Ask `attackers()` which player is behind damage, a kill or an explosion. It follows arrows, pets, TNT,
   end crystals, beds and more back to whoever used them.

10. Add your database to `/worldcore backup`. Save what is not saved yet, then copy, both off the main
    thread:

    ```java
    BatchSaver<Batch> saver = new BatchSaver<>(this, saves, "visits", changes);
    core.includeInBackup(this, file -> saver.saveThen(() -> database.backUpTo(file)));
    ```

    With only a `SaveQueue`, `saves.submit(() -> database.backUpTo(file))` does the copy and gives the future.

    `saves` is a `new SaveQueue(this)`. Use it for everything your plugin does with its database while the
    server runs: it uses the server's async tasks, but keeps saves in order. `changes` tells the `BatchSaver` how to
    take, write and put back what is unsaved. Call `saver.save()` regularly: it writes one batch at a time, and a
    batch that fails is saved with the next one. In `onDisable`, call `saver.finish(30)`, which saves what is
    left, and close the database. Without a `BatchSaver`, call `saves.finish(30)` and save what is left yourself.

11. Read `config.yml` with `ConfigFile`. It reports broken YAML, wrong types and unknown settings by
    comparing with the file in your jar. Describe settings that admins name themselves with `Examples`, and
    check ranges in the reader with `ConfigReader`:

    ```java
    Settings settings = ConfigFile.loadOrDisable(this, () -> ConfigFile.load(this, ConfigFile.Examples.NONE,
            (config, warnings) -> {
                ConfigReader in = new ConfigReader();
                Settings read = new Settings(in.integer(config, "limit", 5, 1)); // 5 if absent, at least 1
                if (!in.errors().isEmpty()) {
                    throw new ConfigException(in.errors());
                }
                return read;
            }));
    if (settings == null) {
        return; // the file is broken; the problems are logged and the plugin is disabled
    }
    ```

    `ConfigReader.material` and `entityType` find a material or mob by name. An unknown name is always an error.

    `Durations` reads and writes times such as `1h30m`.

12. Use `playerName(id)` and `playerId(name)` for players who may be offline, instead of storing names.
    They never ask Mojang. `displayName(id)` gives the id as text if the name is unknown, and
    `Commands.knownPlayer` tells the sender when nobody has the name they typed. Use `placeName` for the settlement or `Wilderness`, `hasTag` to look for a tag on
    the overlays and base region at a block, and `regionsAt` if their order matters.

13. Tell players things with `publish`, never with `Player#sendMessage`, `showTitle` or `playSound`. Say what
    it is and whom it concerns. WorldCore decides who sees it, so don't check settings or permissions first:

    ```java
    core.publish(Notice.news(world.getPlayers()).chat(text).title(title)); // hidden by notices off
    core.publish(Notice.newsForEveryone().about(target).chat(text));       // the target always sees it
    core.publish(Notice.answer(player).chat(text));                        // always shown
    ```

14. In commands, use `Commands` for coloured replies, permission and player checks, tab completion and
    reloading `config.yml`.

15. Wrap calls that must not stop your own work in a `FailureLog`, which logs each kind of failure once.
    `PluginLink` is a base class with one, and with the calls most plugins need: notices, action bar messages, sidebar
    sections, backups, player names and attackers. Extend it for the class that holds your calls to WorldCore, and call `WorldCore.connect` in that class.

16. Ask `containers()` whose a chest, barrel or other container is: a player's, or that of the place around it, such
    as a village. Players own the ones they place, except in creative mode. WorldCore only tells whose it is; what
    follows from that is up to your plugin.

17. Tell blocks that players placed from natural ones with `placedBlocks()`. WorldCore remembers only what plugins ask
    for, so first call `namespace.rememberPlaced(block -> Tag.LOGS.isTagged(block.getType()))`, with as few
    blocks as you need. While a block is being destroyed, listeners of any priority still see that it was placed.
    In explosion events, check `Explosions.destroyBlocks(event.getExplosionResult())` first: some only trigger blocks.

18. Take and pay money with `economy(this)`, which uses VaultUnlocked or the older Vault API. Ask for it each time: it is
    empty while the server has no economy. `take` and `give` tell whether the money moved.

`BatchSaver` belongs on the main thread too. Apart from `Database`, `SaveQueue`, `ConfigFile`, `ConfigReader`, `Durations` and `FailureLog`, use the API on the main server thread only.

Unit tests can use `FakeWorldCore` from the
`worldcore-testing` artifact, which follows the same claim, ownership and property rules without a
server:

```kotlin
testImplementation("dev.example.worldcore:worldcore-testing:1.0.0-26.1-SNAPSHOT")
```

## Building

- `make build` runs the tests and builds the plugin jar.
- Axion takes the version from Git tags. With no tags it is `1.0.0-SNAPSHOT`. Each push to `master` that
  changes source or Gradle files replaces the published snapshot, and the plugins build against the latest
  one. After a tag such as `v1.0.0` the next snapshot is `1.0.1-SNAPSHOT`, so the plugins'
  `worldCoreVersion` has to change too.
- To build a plugin against WorldCore changes that are not pushed yet, run this in the plugin's folder:
  `./gradlew --no-daemon --include-build ../mc-plugin-worldcore test jar`.
- `.forgejo/workflows/ci.yml` builds and tests every Paper version in the `Makefile` on each push to
  `master`, pull request and `v*` tag. Pushes to `master` and pull requests that change no source or
  Gradle files are skipped; the `paths` lists in the workflow say which files count. As each one
  passes, a push to `master` publishes snapshots of `worldcore-api`, `worldcore-testing` and the
  installable `worldcore-plugin`, such as `1.0.0-26.1-SNAPSHOT`. A tag such as `v1.0.0` publishes
  `1.0.0-26.1` and so on, then creates a release without attached files. Publishing needs the
  Actions secret `PACKAGES_TOKEN`: an access token with the `write:package` scope.
- `./gradlew :worldcore-plugin:lookupBenchmark` times base region lookups on 5,000 regions. It is a
  plain program, not a test.
