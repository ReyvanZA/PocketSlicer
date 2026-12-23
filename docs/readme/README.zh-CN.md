<div align="center">

<img src="../images/icon.svg" width="96" alt="PocketSlicer 图标">

# PocketSlicer

**用您自己的 OrcaSlicer 设置，在 Android 手机上把 3D 模型切片成 G-code。**

无需电脑，无需云端，无需账号。打开 STL、OBJ、STEP 或 3MF 文件，点按“切片”，再把 G-code 发送到您的打印机。

[English](../../README.md) · [Deutsch](README.de.md) · [Français](README.fr.md) · [Español](README.es.md) · [Nederlands](README.nl.md) · **简体中文**

[![下载测试版](https://img.shields.io/github/v/release/ReyvanZA/PocketSlicer?include_prereleases&label=%E4%B8%8B%E8%BD%BD%E6%B5%8B%E8%AF%95%E7%89%88&color=1F6F5C)](https://github.com/ReyvanZA/PocketSlicer/releases)
![Android 10+](https://img.shields.io/badge/Android-10%2B-1F6F5C)
[![许可证：AGPL-3.0](https://img.shields.io/badge/%E8%AE%B8%E5%8F%AF%E8%AF%81-AGPL--3.0-1F6F5C)](../../LICENSE)

<sub>Powered by the OrcaSlicer engine · 并非由 OrcaSlicer 项目开发或认可</sub>

</div>

<p align="center">
  <img src="../screenshots/02-model.png" width="30%" alt="已打开的 3MF 项目，显示尺寸、适配检查和模型工具">
  &nbsp;
  <img src="../screenshots/09-3d-view.png" width="30%" alt="3D 视图：打印机热床上的盘">
  &nbsp;
  <img src="../screenshots/05-result.png" width="30%" alt="切片完成：打印时间、耗材和费用">
</p>

<sub>截图中的应用为英文界面。</sub>

## 为什么选择 PocketSlicer

您在手机上找到了一个模型，打印机就在旁边，而电脑是关着的。PocketSlicer 直接在手机上运行真正的 OrcaSlicer 切片引擎，因此它生成的 G-code 与您的电脑在相同设置下生成的一样。

- **用您自己的设置，而不是通用设置。** 导入您在电脑上用 OrcaSlicer 保存的项目或切片生成的 G-code，手机就会使用完全相同的打印机、材料和工艺设置。
- **离线可用。** 切片在手机上完成，您的模型和设置不会离开手机。应用无需账号，也没有后台服务器。只有在您要求时，应用才会使用网络：从您分享或粘贴的链接下载模型，或把 G-code 发送到您自己的打印机。
- **速度快。** 在 Galaxy S24 上，20 毫米测试立方体的切片不到一秒；较大的模型也只需几秒。
- **切片前先看一看。** 3D 视图会显示盘在您打印机热床上的样子，每次缩放、放平或居中之后都会更新，因此放不下的模型一眼就能看出。
- **直达打印机。** 点一下，就能通过您的家庭网络把 G-code 发送到 Klipper 打印机（Mainsail）或 OctoPrint，无需携带 SD 卡。
- **为手机而设计。** 按钮大，从打开文件到生成 G-code 只需几步，最前面只放您常改的设置，其他设置搜索一下就能找到。在平板上，或手机横过来时，同样的界面会并排显示两个窗格。

## 功能一览

- 📂 **打开模型：** STL、3MF、OBJ（作为单色模型）和 STEP（CAD 文件，在手机上用 OrcaSlicer 的 CAD 内核转换为网格），可通过文件选择器、“打开方式”、从其他应用分享或链接打开（直接的 https 文件链接、GitHub 和 Dropbox；需要登录的网站，如 Printables、Thingiverse 和 MakerWorld，不支持通过链接打开，请先在网站上下载文件）。
- 🧩 **3MF 项目：** 选择盘，保留电脑上的摆放或在热床上居中。项目中的对象、零件和修改器自带的设置会在切片时使用。
- 🧊 **3D 视图：** 按切片时的样子显示盘；放不下的部分显示为橙色。切片之后，可以逐层查看 G-code。
- 📐 **模型工具：** 放平、点按某个面使其贴到热床上、移动和旋转、缩放、修正以英寸或厘米绘制的模型、缩放到适合热床的大小，每次更改后都会进行适配检查。
- ⚙️ **配置：** 像 OrcaSlicer 一样，打印机、材料和工艺配置各自独立。可从 OrcaSlicer 项目（.3mf）或 OrcaSlicer 的 G-code 导入，也可以编辑、保存、重命名、复制或删除。
- 🧪 **校准打印：** 温度塔、流量、Pressure Advance 塔和回抽塔；结果可以保存到您的配置中。
- 🖨️ **发送到 Mainsail 或 OctoPrint：** 可以只发送，也可以直接开始打印；之后应用会显示进度、温度和状态，支持暂停、继续和取消，也可以按需显示打印机的摄像头。
- ⏱️ **结果：** 打印时间、耗材用量和耗材费用，然后保存或分享 G-code。
- 🌍 **语言：** 英语、德语、法语、西班牙语、荷兰语和简体中文。设置的名称和帮助文字来自 OrcaSlicer 自己的翻译。应用的其他文字由 AI（Claude）翻译并经过检查；目前还没有母语者审读过，欢迎指正。
- 🛡️ **安全切片：** 引擎在独立的进程中运行，通知里有“取消”按钮。引擎崩溃或内存不足不会拖垮应用。

## 安装

PocketSlicer 目前是**测试版**，尚未上架 Play 商店。您可以直接从本页安装。需要运行 Android 10 或更高版本的 64 位手机（2019 年以来的几乎所有手机）。

1. **在手机上下载 APK。** 打开[最新版本](https://github.com/ReyvanZA/PocketSlicer/releases)，在 **Assets** 下点按 `PocketSlicer-<版本>.apk`。
2. **打开下载的文件。** 点按下载通知，或在**文件 → 下载**中找到该文件。
3. **允许安装。** 第一次安装时，Android 会询问是否允许您的浏览器（或文件应用）安装应用。点按**设置**，打开**允许来自此来源的应用**，然后返回。
4. **点按安装。** Google Play 保护机制可能会提示无法识别此应用，因为它并非来自 Play 商店。点按**更多详情 → 仍然安装**。
5. **打开 PocketSlicer。** 出现提示时，请允许通知：切片进度和“取消”按钮就在通知里。

更新时步骤相同：把新的 APK 直接装在旧版本上，您的配置会保留。

## 一分钟完成第一次切片

1. **带上您的设置（只需一次）。** 在电脑上的 OrcaSlicer 中，打开一个在您的打印机上打印效果很好的项目并保存（**文件 → 保存项目**，得到一个 `.3mf`），或保留 OrcaSlicer 切片生成的 G-code。把该文件复制到手机，然后在 PocketSlicer 中打开菜单 ⋮ → **管理配置**，点按**从 OrcaSlicer 导入**。PocketSlicer 自带一个 Ender 3 Pro 配置，所以您也可以直接试用。
2. **打开模型。** 点按**打开模型**，或用 PocketSlicer 打开下载目录中的 STL、OBJ、STEP 或 3MF 文件。
3. **检查盘。** 太大，或者是按英寸绘制的？点一下就能解决：**缩放到合适大小**或**英寸 → mm**。“准备”下的 **3D** 视图会显示模型在热床上的样子。
4. **切片。** 点按底部的**切片**，再点按**预览**，逐层查看按类型着色的 G-code（墙、填充、支撑）。然后点按**保存 G-code**或**分享 G-code**，把它存到打印机的 SD 卡或 U 盘，或通过打印机的网页界面上传。您也可以把它直接发送到 Klipper 打印机（通过 Mainsail）或由 OctoPrint 控制的打印机。

## 测试版说明

本测试版面向想在手机上试用切片并愿意向我们反馈的用户。它已在三星 Galaxy S24 和 Creality Ender 3 Pro（Marlin）上测试，并且每次更改时都会把引擎的输出与电脑版 OrcaSlicer 2.5.3 进行比对。

- 仅支持单挤出机。OrcaSlicer 项目中的对象、零件、修改器和高度范围自带的设置会被使用并显示，但不能在手机上编辑。盘自身的设置、支撑添加器、支撑屏蔽器以及涂绘内容会被跳过，并给出提示。
- 发送到 OctoPrint 已用 OctoPrint 1.11.8 和 2.0.3 及其虚拟打印机测试过，尚未在连接 OctoPrint 的真实打印机上测试。
- 3D 视图显示模型在热床上的样子，切片后逐层显示 G-code 的挤出路径。空驶路径不显示。
- 内存很小的手机上，非常大的模型可能会内存不足；应用会先给您警告。
- 发现了问题，或者在您的手机和打印机上运行良好？请[提交 issue](https://github.com/ReyvanZA/PocketSlicer/issues)，并附上手机型号，如果可以，再附上模型文件。

## 延伸阅读

路线图和面向开发者的信息以英文提供，见[英文 README](../../README.md#roadmap)。面向开发者的文档在 [docs](../PLAN.md) 文件夹中。

## 许可证

PocketSlicer 是自由软件，与 OrcaSlicer 一样采用 GNU Affero 通用公共许可证 v3.0。详见 [LICENSE](../../LICENSE) 和 [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md)。

PocketSlicer 由 OrcaSlicer 引擎驱动（Powered by the OrcaSlicer engine）。它与 OrcaSlicer 项目没有隶属关系，也未获得其认可。
