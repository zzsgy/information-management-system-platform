# 主题与界面字体

登录后点击右上角姓名，选择“主题设置”可更换背景与配色，选择“字体设置”可更换界面字体并预览字样。两个入口分别打开各自的设置窗口，选择后即时生效。在主题窗口点击“恢复默认”会切换为标准蓝，在字体窗口点击则恢复系统字体。点击“完成”、右上角关闭按钮或按 Esc 可关闭当前窗口。同一菜单内的“个人信息”可查看本人资料，“布局展示”可切换顶部卡片和左侧导航，“退出登录”位于菜单底部分隔线下方。

经典配色包含标准蓝、清朗青、温润柔砂、沉静绿、雅致紫、暖纸墨金六种纯色主题；图片主题包含“青岚水彩、暖阳流金、星河极光、浅纸草木”。四张图片由用户提供，原文件保存在 `web/src/platform/assets/themes/`，不修改图中的标记。图片作为界面背景并叠加柔和浅色遮罩，卡片、表格、输入框与弹窗使用相应色调的可读表面；深色极光使用独立的文字与状态色。第五张截图仅用于定位入口，不作为主题。

主题与字体保存在当前浏览器，分别使用 `ims-appearance-theme` 和 `ims-appearance-font`。刷新会恢复选择，其他同源标签页会同步。存储不可用时仍即时应用，非法值回退到默认项。

姓名菜单中的“首页词设置”用于管理欢迎栏里的句子。员工可以固定自己的某一句，也可以在刷新时从个人清单、在线语录库或两者中随机抽取。点击“保存”后，个人清单、固定项和展示方式随账号跨电脑同步。在线模式由服务端向古诗词·一言请求“人生·励志”分类，只发送公共取句请求。网络不可用时，页面可以显示备用诗句。[古诗词·一言接口说明](https://github.com/xenv/gushici#使用)

主平台、独立档案工作台和独立打印入口的屏幕工具栏共用界面字体。文档原件和获批打印的纸张沿用自身内容与排版。字体通过同源 `@font-face` 按实际选择加载，`font-display: swap` 让等候期间的文字仍可阅读。字体页显示加载状态，加载失败时使用系统回退字体。各类页面的布局和主题用法见[网页设计语言](../web-design-language.md)。

## 随包字体及来源

| 显示名称 | 文件及来源 | 授权 |
| --- | --- | --- |
| 思源黑体（Noto Sans SC） | `web/public/fonts/noto-sans-sc/NotoSansSC.ttf`，[Google Fonts](https://github.com/google/fonts/tree/main/ofl/notosanssc) | SIL OFL 1.1 |
| 思源宋体（Noto Serif SC） | `web/public/fonts/noto-serif-sc/NotoSerifSC.ttf`，[Google Fonts](https://github.com/google/fonts/tree/main/ofl/notoserifsc) | SIL OFL 1.1 |
| 霞鹜文楷（LXGW WenKai） | `web/public/fonts/lxgw-wenkai/LXGWWenKai-Regular.ttf`，[官方 v1.530](https://github.com/lxgw/LxgwWenKai/releases/tag/v1.530) | SIL OFL 1.1 |

使用官方原始字体文件，不修改、子集化或重新编码。相邻 `OFL.txt` 保存原版权声明、保留字体名说明与许可证全文，并随构建一起分发。字体设置窗口提供同源授权文件链接。校验摘要见 `web/public/fonts/checksums.json`。

OFL 允许免费使用及随软件嵌入分发，包括商用，但须保留原版权和许可，不能单独出售字体，也不能擅自以保留字体名发布修改版。具体以各字体随包的完整 OFL 原文为准。系统默认项仅使用设备已有字体，不复制或分发设备字体文件。
