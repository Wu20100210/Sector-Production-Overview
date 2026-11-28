# Sector Production Overview

A Mindustry Kotlin mod that shows the production of every captured sector **of the current planet** in one window.

Open the planet map (`N` by default in campaign), pick the planet you want to inspect, then press the
**产量总览 / Production Overview** button at the top of the screen. The window shows:

- the combined production, launches and receives of all captured sectors on that planet (per item, per minute);
- every captured sector with its **产量 / output**, **发射 / launch** (export) and **接收 / receive**
  (import) rates — launch/receive rows are hidden when a sector has none;
- where a sector launches to (`→ destination`) and which sectors send resources to it (`← sources`);
- a warning icon for sectors that are under attack;
- a sort bar: **名称 / 产量 / 发射 / 接收**, where the resource button next to **名称** chooses *which
  single resource* the numeric sorts are based on. Clicking the active entry flips ascending/descending
  order. By default the most produced resource on the planet is picked automatically; the picker lists
  the resources that actually appear on the planet;
- click a sector's name (or its icon) to close the window and jump to that sector on the planet map.

Values are the same per-sector statistics the vanilla sector stats panel uses (averaged over the last
second of simulation), so idle bases show up as having no recorded production. The UI is localized
(`assets/bundles/bundle.properties` and `bundle_zh_CN.properties`).

The project is based on the Mindustry Kotlin Mod Template, so the build instructions below still apply.

## Building for Desktop Testing

1. Install JDK 17.
2. Run `gradlew jar` [1].
3. Your mod jar will be in the `build/libs` directory. **Only use this version for testing on desktop. It will not work with Android.**
To build an Android-compatible version, you need the Android SDK. You can either let Github Actions handle this, or set it up yourself. See steps below.

## Building through Github Actions

This repository is set up with Github Actions CI to automatically build the mod for you every commit. This requires a Github repository, for obvious reasons.
To get a jar file that works for every platform, do the following:
1. Make a Github repository with your mod name, and upload the contents of this repo to it. Perform any modifications necessary, then commit and push. 
2. Check the "Actions" tab on your repository page. Select the most recent commit in the list. If it completed successfully, there should be a download link under the "Artifacts" section. 
3. Click the download link (should be the name of your repo). Import the jar contained within in Mindustry. This version should work both on Android and Desktop.

## Building Locally

Building locally takes more time to set up, but shouldn't be a problem if you've done Android development before.
1. Download the Android SDK, unzip it and set the `ANDROID_HOME` environment variable to its location.
2. Make sure you have API level 30 installed, as well as any recent version of build tools (e.g. 30.0.1)
3. Add a build-tools folder to your PATH. For main, if you have `30.0.1` installed, that would be `$ANDROID_HOME/build-tools/30.0.1`.
4. Run `gradlew deploy`. If you did everything correctlly, this will create a jar file in the `build/libs` directory that can be run on both Android and desktop. 

--- 

*[1]* *On Linux/Mac it's `./gradlew`, but if you're using Linux I assume you know how to run executables properly anyway.*  
