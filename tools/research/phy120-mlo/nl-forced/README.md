# hu-mlo-nl：Root netlink 强制 link 调用原型

研究工具，不是产品激活后端。目标是绕过原厂 hostapd 的“第二接口仍用第一个
netdev”限制，直接向 nl80211 请求把第二个 vdev 作为第一个 MLD 的 link。

它只实现固定命令和固定属性，不接受任意 netlink 属性或任意接口名；所有写命令
要求内核 ACK，失败返回 errno，不自动重试。仅 Root（UID 0）可运行。

## 构建

```sh
cargo fmt -- --check
cargo clippy --offline --all-targets -- -D warnings
cargo test --offline
cargo build --offline --release --target aarch64-unknown-linux-musl
```

产物：`target/aarch64-unknown-linux-musl/release/hu-mlo-nl`（约 362 KB，
静态 aarch64，不进入产品 core）。

## 命令

```text
hu-mlo-nl get <ifindex> <wiphy>
hu-mlo-nl new-ap --ifname <name> --wiphy <n> [--mld-addr <mac>] [--link-id <n>] [--dry-run]
hu-mlo-nl add-link --ifindex <n> --link-id <n> [--mld-addr <mac>] [--mac <mac>] \
                   [--freq <mhz>] [--width <n>] [--center <mhz>] [--dry-run]
hu-mlo-nl del-link --ifindex <n> --link-id <n>
hu-mlo-nl del-iface --ifindex <n>
```

- 只接受 `hmlo` 前缀的 ASCII 小写接口名（长度 1..15）。
- MAC 必须是 6 段十六进制、单播、非全零。
- `link-id` 0..15，`freq`/`center` 2400..6000，`width` 0..8。
- `--dry-run` 只打印将要发送的属性 ID/长度，不发包。

## 实验矩阵（按顺序，单变量）

| 步骤 | 命令 | 目的 |
|---|---|---|
| A | `new-ap --ifname hmlo... --wiphy <n> --mld-addr <common> --link-id 1` | 创建时就声明 MLD 归属；看驱动是否接受 |
| B | `add-link --ifindex <second> --link-id 1 --mld-addr <common> --mac <second> --freq 5745 --width 3 --center 5775` | 在第二个 netdev 上 attach link1 |
| C | `add-link --ifindex <first> --link-id 1 --mld-addr <common> --mac <second> --freq 5745 --width 3 --center 5775` | 带完整信道，看 QCA 是否只在缺信道时复用 vdev2 |
| D | QCA vendor subcmd/debugfs（待 REA/静态分析确认） | 厂商 MLD attach 入口 |

每一步前后用 `get <ifindex> <wiphy>` 读取 `MLO_LINKS`/`MLD_ADDR`；只有
两个 netdev 都 native `ENABLED`、内核各有一条 link、频率/频宽正确、同一
MLD 且 link ID 不同，才算 L3 通过。

## 安全边界

- 不删除/绕过 `-114` 的 beacon 检查；
- 不把 `ADD_LINK` 返回 0 当成成功；必须读回内核 link；
- 失败按 PID/starttime/socket/ifindex 清理，不自动重试；
- 不修改国家码、SELinux、驱动文件、固件、保存热点配置/checkpoint；
- 真机写入前需要用户当次审核。
