"""Check the two ZIPs against the local checkout. Run after build demoZip sourceZip."""
from hashlib import sha256
from pathlib import Path
from zipfile import ZipFile
import json

base=Path(__file__).resolve().parents[1]
meta=json.loads((base/"src/main/resources/fabric.mod.json").read_bytes())
version=meta["version"]
dist=base/"build/distributions"
jar=base/f"build/libs/blick-{version}.jar"
demo=dist/f"Blick-{version}-MC1.20.1-Fabric.zip"
sources=dist/f"Blick-{version}-source.zip"

with ZipFile(jar) as j, ZipFile(demo) as z, ZipFile(sources) as s:
    for f in (j,z,s):
        assert f.testzip() is None and len(set(f.namelist()))==len(f.namelist())
        assert all(not name.startswith("/") and ".." not in name.split("/") for name in f.namelist())
    for name in j.namelist():
        assert "smoke" not in name.lower(), name
        if name.endswith(".class"):
            assert int.from_bytes(j.read(name)[6:8],"big")==61, name
    assert json.loads(j.read("fabric.mod.json"))["version"]==version
    for cl in ["FrameClock","FrameWindow","FramePacer","StreamBudget","FramePipe","FrameSize","Jpeg","LiveView",
               "OrbitPass","OrbitPose","RemoteOrbit","CameraSettings","PartyRelay","GifEmote","SignalHud",
               "SignalLayout","SignalBeacon","PictureMarks","PicturePointer","VideoRelay","EmotePicker","EmoteWheel",
               "Blick","BlickClient","BodyStatus","FieldGuide","SightView","HudLayout","InsetEditor","XaeroBridge","mixin/FramebufferMixin"]:
        assert f"dev/blick/{cl}.class" in j.namelist(), cl
    assert b"net/minecraft/class_310" in j.read("dev/blick/BlickClient.class")
    assert not any(f.endswith(("Smoke.class","Pier.class","ServerChecks.class","PerfProbe.class","ReconnectProbe.class","FrameFilm.class",
                               "GifChecks.class","HudChecks.class")) for f in j.namelist())
    sounds=json.loads(j.read("assets/blick/sounds.json"))
    assert len(sounds)==16
    for sound in sounds:
        assert j.read(f"assets/blick/sounds/{sound}.ogg").startswith(b"OggS")
    assert z.read("mods/"+jar.name)==jar.read_bytes()
    deps=[n for n in z.namelist() if n.endswith(".jar")]
    assert len(deps)==2 and any(n.startswith("mods/fabric-api-") for n in deps)
    for name in ("README.md","examples/sprout.anim.png","examples/wish.gif"):
        assert z.read(name)==(base/name).read_bytes()==s.read(name)
    for name in ("gradlew.bat","gradlew","gradle/wrapper/gradle-wrapper.jar","build.gradle","smoke.gradle",
                 "server-checks.gradle","src/serverChecks/java/dev/blick/ServerChecks.java",
                 "tools/check_release.py","tools/check_performance.py","tools/record_demo.py","tools/compare_fps.py",
                 "src/smoke/java/dev/blick/Smoke.java","src/main/java/dev/blick/OrbitPass.java"):
        assert s.read(name)==(base/name).read_bytes()
    for name in s.namelist():
        if name.endswith("/"):continue
        assert not name.startswith(("build/","run/",".gradle/")) and s.read(name)==(base/name).read_bytes()
    for p in (base/"src").rglob("*"):
        if p.is_file():assert p.relative_to(base).as_posix() in s.namelist(), p
    print("Demo contents", z.namelist())
for p in (demo,jar,sources):
    print(sha256(p.read_bytes()).hexdigest(), p.stat().st_size, p.name)
