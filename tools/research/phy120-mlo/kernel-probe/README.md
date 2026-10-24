# Root 内核链路读取器

本工具仅发 GETFAMILY 和 GET_INTERFACE，不包含写入、vendor或启动命令。使用实际 UID0、正数 IFINDEX 和非负 WIPHY；3秒总期限，验证内核来源、序号、响应命令及属性长度。

```
./hu-mlo-kernel-read IFINDEX WIPHY
cargo fmt -- --check
cargo test --offline
cargo clippy --offline --all-targets -- -D warnings
cargo build --offline --release --target aarch64-unknown-linux-musl
```

MLO_LINKS=312、LINK_ID=313。nested_index不是link ID，顶层信道不复制成逐link信道；频率/带宽缺失保留null。仅输出地址是否存在，不输出值。

真实PHY120已回报link0=5180MHz、宽度枚举3(80MHz)、center5210；第二link可存在而没有频率。这不证明客户端关联、并发或HBS。无属性也不能证明硬件不支持。

ABI编号由主机和NDKr29头交叉核对，结合本机回包及同哈希原厂hostapd使用313的证据；不把公共头当作设备内核源码。完整静态依据及实测见本轮报告/交付证据包。

只依赖libc的Rust绑定，与产品core构建隔离。13项测试、fmt/Clippy及ARM64构建通过；工具354056字节，产品core预算不变。
