from pathlib import Path
import shutil
from pythonforandroid.recipe import  info
from pythonforandroid.recipe import PythonRecipe


class ExoPlayerRecipe(PythonRecipe):
    version = "1.4.0"
    # url = "https://github.com/SNEHASISHROY-125/ExoPlayer/archive/refs/tags/v{version}.tar.gz"
    url = None
  
    depends = ["python3", "pyjnius", "html2pdf-android"]

    def build_arch(self, arch):
        # Installs the Python package first.
        super().build_arch(arch)

        source_root = Path(self.get_build_dir(arch.arch))
        java_root = (
            source_root
            / "html2pdf"
            / "libs"
        )

        if not java_root.is_dir():
            info('Html2pdf Provider: Java Files not found')
            raise FileNotFoundError(
                f"Java source directory missing: {java_root}"
            )

        # The standard SDL2 bootstrap typically compiles Java
        # sources from its generated app's src/main/java tree.
        destination = (
            Path(self.ctx.bootstrap.build_dir)
            / "src"
            / "main"
            / "java"
        )

        for source in java_root.rglob("*.java"):
            relative = source.relative_to(java_root)
            target = destination / relative
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(source, target)
            info('Html2pdf Provider: Java added to ', target)


recipe = ExoPlayerRecipe()
