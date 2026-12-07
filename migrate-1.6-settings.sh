#!/system/bin/sh
# 在覆盖安装 1.6 前用设备端 root 运行一次。只复制 BackHold 自己的设置。
set -eu
pkg=com.superyao.backhold
version=$(dumpsys package "$pkg" | sed -n 's/^ *versionName=//p' | head -n 1)
[ "$version" = 1.6 ] || { echo 'No BackHold 1.6 migration needed'; exit 0; }
[ "$(am get-current-user)" = 0 ] || { echo 'Expected the primary user' >&2; exit 1; }
source_file=''
for file in /data/misc/*/prefs/$pkg/gesture.xml /data/misc/apexdata/*/prefs/$pkg/gesture.xml; do
  [ -f "$file" ] || continue
  [ -z "$source_file" ] || { echo 'Multiple legacy snapshots found' >&2; exit 1; }
  source_file=$file
done
[ -n "$source_file" ] || { echo 'No saved BackHold 1.6 parameters'; exit 0; }

app=/data/user_de/0/$pkg
uid=$(stat -c %u "$app")
gid=$(stat -c %g "$app")
dir=$app/shared_prefs
umask 077
mkdir -p "$dir"
chown "$uid:$gid" "$dir"
temp=$(mktemp "$dir/gesture-migration.XXXXXX")
trap 'rm -f "$temp"' EXIT
cat "$source_file" > "$temp"
chown "$uid:$gid" "$temp"
restorecon "$dir" "$temp"
mv "$temp" "$dir/gesture.xml"
echo 'BackHold 1.6 parameters staged for import'
