# EnderVaults

Open your ender chest anywhere, and unlock more of them.

EnderVaults gives players instant access to their normal Minecraft ender chest with `/ec` or by right-clicking with an ender chest in hand. On top of that, players can buy extra vaults (up to 45) or get them with a rank.

One jar for Spigot, Paper and Folia, Minecraft 1.7.10 to 26.x. No required dependencies.

## Features

- **Open anywhere**: `/ec`, or right-click the air with an ender chest in hand
- **Extra vaults**: separate storage for each one, bought with money or coins, or granted by permission
- **Sizes per rank**: 1 to 6 rows with a permission
- **Menu** showing all vaults and prices, with a confirmation before buying
- **Admin tools**: view and edit other players' vaults, even while they are offline
- **Safe storage**: vaults are saved on close, on disconnect, on shutdown and at intervals. Files are replaced atomically. Damaged files are never overwritten, and items that cannot be read or no longer fit are kept instead of deleted
- **Existing items stay put**: vault 1 is the vanilla ender chest, so nothing needs to be migrated

## Commands

| Command | Description | Permission |
|---|---|---|
| `/ec` (`/echest`, `/enderchest`, `/ev`) | Open your ender chest | `endervaults.use` |
| `/ec <number>` | Open a vault | `endervaults.open.<number>` |
| `/ec list` | Show all vaults | `endervaults.use` |
| `/ec buy <number>` | Buy a vault | `endervaults.buy` |
| `/aec <player> [number]` | Open another player's vault | `endervaults.admin` |
| `/ec admin give <player> <number>` | Unlock vaults up to that number | `endervaults.admin` |
| `/ec admin reset <player>` | Lock all but vault 1 (items are kept) | `endervaults.admin` |
| `/ec admin clear <player> <number> confirm` | Delete the items in a vault | `endervaults.admin` |
| `/ec admin coins <give\|take\|set> <player> <amount>` | Change built-in coins | `endervaults.admin` |
| `/ec admin info <player>` | Show a player's vaults | `endervaults.admin` |
| `/ec admin reload` | Reload the configuration | `endervaults.admin` |

If another plugin such as EssentialsX also has `/ec`, use `/echest`, `/ev` or `/endervaults:ec`.

## Other permissions

| Permission | Default | Description |
|---|---|---|
| `endervaults.interact` | everyone | Open with an ender chest in hand |
| `endervaults.vaults.<number>` | nobody | Own that many vaults for free |
| `endervaults.rows.<1-6>` | nobody | Vaults with that many rows (set `vault-rows` lower first) |

## Optional integrations

- **Vault** and an economy plugin: buy vaults with money. Vault 1.7.3 does not start on Minecraft 1.7.10, so use an older Vault release there. On Folia use VaultUnlocked, because the original Vault does not run there
- **PlayerPoints**: buy vaults with coins. Alternatively use the built-in coins (`use-custom-coins`)
- **PlaceholderAPI**: `%endervaults_unlocked%`, `%endervaults_max_vaults%`, `%endervaults_coins%`, and any placeholder in menu titles

## Limitations

- Data is stored on the server itself. Vaults are not shared between servers in a network
- Another player's vault 1 can only be opened while they are online, and not on Folia. Set `vault-1-is-enderchest: false` to store it like the others, which removes both limits. Items already in the vanilla ender chests are not moved and are only reachable while the setting is `true`
- On Folia only one person at a time can have a vault open

## Installation

Put the jar in the `plugins` folder and restart. Settings are in `plugins/EnderVaults/config.yml`.

## Building from source

Requires a JDK (8 or newer) and Maven.

```bash
git clone https://github.com/XreatLabs/EnderVault.git
cd EnderVault
mvn clean package
```

The jar is written to `target/`.
