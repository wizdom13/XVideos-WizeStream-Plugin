# XVideos service icon

`service-icon.svg` is the editable source for `../src/main/resources/icon.png`.
The PNG is a **256 × 256**, single-color image on a transparent background. WizeStream
tints service icons for the active theme, so the background stays transparent.

This is original XV monogram artwork by WizeStream contributors, licensed under
GPL-3.0-or-later. It is a service identifier, not an official provider logo.

Render the checked-in PNG after editing the vector:

```sh
inkscape artwork/service-icon.svg --export-type=png --export-width=256 --export-height=256 --export-filename=src/main/resources/icon.png
```

Building the plugin does not require Inkscape. The manifest's `"icon": "icon.png"`
points to the image inside the signed `.ppp`. The packaging task checks that it is
present, decodes, is at most **256 KiB**, and fits within **512 × 512** pixels.
