#!/usr/bin/env bash
# A small Network Storage on this machine for the trial: films, games and a share the launcher can
# write to. The virtual TV reaches it as 10.0.2.2.
set -euo pipefail
# the machine's own list of packages may name versions that are no longer there
for try in 1 2 3; do
  sudo apt-get update -qq && sudo apt-get install -y -qq -o Acquire::Retries=3 samba ffmpeg >/dev/null && break
  [ $try = 3 ] && exit 1
  sleep 15
done
root=/srv/trial
sudo mkdir -p $root && sudo chown "$USER" $root
mkdir -p $root/Filmek $root/Games
ffmpeg -loglevel error -y -f lavfi -i testsrc2=s=1280x720:r=24 -f lavfi -i sine=440 -t 20 -c:v libx264 -preset veryfast -c:a aac $root/film.mp4
while read -r f; do cp $root/film.mp4 "$root/Filmek/$f.mp4"; done <<'L'
Metropolis (1927)
Nosferatu (1922)
The General (1926)
Modern Times (1936)
City Lights (1931)
Casablanca (1942)
Vertigo (1958)
Psycho (1960)
Alien (1979)
Blade Runner (1982)
Amadeus (1984)
Jurassic Park (1993)
Fargo (1996)
The Matrix (1999)
Gladiator (2000)
Amelie (2001)
Ratatouille (2007)
Up (2009)
Inception (2010)
Gravity (2013)
Arrival (2016)
Dunkirk (2017)
Parasite (2019)
Dune (2021)
L
rm $root/film.mp4
# no covers beside them: the launcher looks them up in the long list on the internet
while read -r g; do mkdir -p "$root/Games/$g"; printf 'MZ' > "$root/Games/$g/GAME.EXE"; done <<'L'
Alone in the Dark (1992)
Another World
Blues Brothers, The
Civilization
Commander Keen 4
Day of the Tentacle
Doom II
Dune II
Duke3D
Golden Axe
Grand Prix 2
Indiana Jones and the Fate of Atlantis
Lemmings
Lotus III
Monkey Island 2
Prehistorik 2
Prince of Persia
Quake
SimCity 2000
Stunts
Theme Hospital
Transport Tycoon
UFO Enemy Unknown
Warcraft II
Wolf3D
Worms
L
sudo tee /etc/samba/smb.conf >/dev/null <<E2
[global]
  server min protocol = SMB2
  map to guest = never
  load printers = no
[TV]
  path = $root
  read only = no
  force user = $USER
  valid users = $USER
E2
printf 'trial\ntrial\n' | sudo smbpasswd -s -a "$USER"
sudo systemctl restart smbd
