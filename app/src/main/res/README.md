# app/src/main/res Android 资源

本目录存放 Android 资源系统管理的 XML、图片、字符串、颜色和主题等非 Kotlin 文件。资源以类型子目录组织，并通过生成的 `R` 类引用。

## 子目录

- `values/`：字符串、颜色、尺寸和样式等 XML 资源。

新增 UI 可本地化文本时优先放入 `values/strings.xml`；新增样式或主题时放到相应 values XML。此目录当前的资源较少，Compose 页面主要在代码中声明 UI。
