# 1brc playground

[One Billion Row Challenge (10亿行挑战)](https://github.com/gunnarmorling/1brc)

这是一个多编程语言实现的 10 亿行挑战游乐场，用于比较语法、标准库功能和性能。

## 挑战内容

目标是处理一个包含 10 亿行温度测量值的文本文件，并计算每个气象站的最小值、平均值和最大值温度。

**输入格式:**

```
<string: station name>;<double: measurement>

Hamburg;12.0
Bulawayo;8.9
Palembang;38.8
St. John's;15.2
Cracow;12.6
```

**输出格式（按站点名称字母顺序排序）:**

```
<min>/<mean>/<max>

{Abha=-23.0/18.0/59.2, Abidjan=-16.2/26.0/67.3, Abéché=-10.0/29.4/69.0, Accra=-10.1/26.4/66.4, Addis Ababa=-23.7/16.0/67.0, Adelaide=-27.8/17.3/58.5, ...}
```

**规则:**

- 不允许使用外部库（标准库除外）
- 输入文件约 12 GB
- 解决方案必须正确，并与参考实现产生相同的输出

## 支持的语言

| 语言             | 文件夹                             | 状态 | 说明                     |
| ---------------- | ---------------------------------- | ---- | ------------------------ |
| C                | [c/](c/)                           | TODO | 手动内存管理             |
| Crystal          | [crystal/](crystal/)               | TODO | Ruby 语法，C 性能        |
| JavaScript (Bun) | [javascript-bun/](javascript-bun/) | TODO | 现代 JavaScript 运行时   |
| Ruby (JIT)       | [ruby-jit/](ruby-jit/)             | TODO | Ruby + YJIT/ZJIT         |
| Rust             | [rust/](rust/)                     | TODO | 内存安全，零成本抽象     |
| Scala (JVM)      | [scala-jvm/](scala-jvm/)           | TODO | JVM 函数式编程           |
| Scala (Native)   | [scala-native/](scala-native/)     | TODO | 原生 Scala               |
| Zig              | [zig/](zig/)                       | TODO | 显式控制流，显式内存分配 |
