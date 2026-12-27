import re
import sys
from zipfile import ZipFile, ZipInfo


def generate(output, classes):
    with ZipFile(output, "w") as archive:
        for qualified in sorted(classes):
            if not re.fullmatch(r"org\.chromium(?:\.\w+)+", qualified):
                raise ValueError(qualified)
            package, _, name = qualified.rpartition(".")
            provider = f"Chromium{name}Bindings"
            path = f"{package.replace('.', '/')}/{provider}.java"
            if path in archive.NameToInfo:
                raise ValueError(f"Duplicate provider for {qualified}")
            archive.writestr(ZipInfo(path), f"""package {package};

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl({name}.NativeBindings.class)
public final class {provider} implements {name}.NativeBindings {{
    @Override
    public {name}.Natives get() {{
        return {name}Jni.get();
    }}
}}
""")


if __name__ == "__main__":
    generate(sys.argv[1], sys.argv[2:])
