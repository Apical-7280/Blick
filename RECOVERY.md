# Blick 0.1.0 代码恢复记录

本标签保留可编译的恢复工程。若要安装当时发布的版本，请下载 [原始试玩包](https://github.com/Apical-7280/Blick/releases/download/v0.1.0/Blick-0.1.0-MC1.20.1-Fabric.zip) 或 [原始模组 JAR](https://github.com/Apical-7280/Blick/releases/download/v0.1.0/blick-0.1.0.jar)。

## 文件来源

- 本版没有留存完整的原始源码快照。使用 Vineflower 1.12.0 读取本项目自己的开发用 JAR。某个源文件生成的全部类与 0.8.0 开发包逐字节一致时，沿用 0.8.0 备份中对应的 Java 文件。
- 按原字节码校正相机 Mixin 的类型转换、连续赋值、局部变量作用域及异常处理。原注释和排版无法完整恢复。
- 资源来自本版开发包，README 来自原始试玩包。项目沿用 0.8.0 的 Gradle Wrapper、映射和依赖，按本版调整打包任务。
- README 保留当时的操作说明。原来的多客户端测试工程和录制脚本未随模组发布，文末的 `-Psmoke` 及录制命令不适用于本恢复工程。

## 构建与核对

使用 JDK 21 构建，目标运行时为 Java 17。

```powershell
.\gradlew.bat build demoZip
```

迁移时已完成构建。检查过开发包与发布包的条目、资源、类及方法。此版共 16 个类，忽略调试信息、栈帧和声明顺序后，10 个类的反汇编文本一致。对于其余类，按可达分支比对指令、调用目标及异常处理路径，允许等价的跳转方向与提前返回。

这是静态比对，无法证明所有游戏行为完全一致。恢复工程重新生成的 JAR 与原始 JAR 哈希不同。原始开发用 JAR 保存在 [开发归档](https://github.com/Apical-7280/Blick/releases/download/v0.1.0/Blick-0.1.0-development.zip) 中。

[下载页](https://github.com/Apical-7280/Blick/releases/tag/v0.1.0) · [本版校验值](docs/releases/v0.1.0.sha256)
