#!/bin/bash
set -euo pipefail

cd "$(dirname "$0")/.."
source_dir=app/build/reports/widget-previews
for locale in en ru; do
    qualifier=""
    if [[ $locale == ru ]]; then qualifier="-ru"; fi
    for theme in "" "-night"; do
        dest="app/src/main/res/drawable${qualifier}${theme}-xhdpi"
        mkdir -p "$dest"
        for variant in summary wide latest pace overview consistency top form rank karts actions; do
            cp "$source_dir/$variant-$locale$theme.png" "$dest/widget_${variant}_preview.png"
        done
    done
done
