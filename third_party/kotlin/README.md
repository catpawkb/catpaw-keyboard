# Kotlin 標準函式庫、JetBrains Java Annotations

App 的程式用 Kotlin 寫，打包時會一起帶進去的函式庫（`./gradlew :app:dependencies --configuration releaseRuntimeClasspath`）：

- `org.jetbrains.kotlin:kotlin-stdlib:2.1.21`：Apache License 2.0，Copyright 2010-2024 JetBrains s.r.o and respective authors and developers
  （https://github.com/JetBrains/kotlin）
- `org.jetbrains:annotations:13.0`（kotlin-stdlib 附帶）：Apache License 2.0，
  Copyright 2000-2013 JetBrains s.r.o.；部分檔案 Copyright 2006 Sascha Weinreuter（https://github.com/JetBrains/java-annotations）

`LICENSE.txt`、`NOTICE.txt` 是 Kotlin 原始碼 repo v2.1.21 的 `license/LICENSE.txt`、`license/NOTICE.txt`（原檔未修改）。
兩個函式庫都是 Apache License 2.0，共用同一份授權全文。
