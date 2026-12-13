"""Check the Maven reactor, service boundaries and packaged deployment units without Docker."""
import argparse
import json
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path
from zipfile import ZipFile, BadZipFile

ROOT = Path(__file__).resolve().parents[2]
CATALOG = ROOT / "docs/architecture-audit/service-catalog.json"
# Existing read during webhook dispatch. No general repository exemption for CAM controllers.
REVIEWED_READS = {("contract-asset-management", "SignatureEnvelopeWebhookController",
                   "SignatureEnvelopeRepository")}


def inspect_reactor(root):
    backend = root / "backend"
    paths = [p.text for p in ET.parse(backend / "pom.xml").findall("./{*}modules/{*}module")]
    actual = {str(p.parent.relative_to(backend)) for tree in ("libs", "services")
              for p in (backend / tree).glob("*/pom.xml")}
    if set(paths) != actual or len(paths) != len(actual):
        raise ValueError(f"reactor and disk disagree (or duplicate modules): {sorted(actual ^ set(paths))}")
    modules = {}
    for path in sorted(paths):
        module = backend / path
        pom = ET.parse(module / "pom.xml")
        name = pom.findtext("./{*}artifactId")
        if name != module.name or name in modules:
            raise ValueError(f"ambiguous module identity {path}: {name}")
        dependencies = sorted({dep.findtext("{*}artifactId")
                               for dep in pom.findall(".//{*}dependencies/{*}dependency")
                               if dep.findtext("{*}groupId") in ("com.opencrm", "${project.groupId}")
                               and dep.findtext("{*}scope") != "test"})
        sources = module / "src/main/java/com/opencrm"
        packages = [p.name for p in sources.iterdir() if p.is_dir()]
        if len(packages) != 1:
            raise ValueError(f"{name} needs one owned package, found {packages}")
        imports, controllers, direct, unbounded = set(), [], [], []
        for file in sorted(sources.rglob("*.java")):
            code = file.read_text(encoding="utf-8")
            imports.update(re.findall(r"(?m)^\s*import\s+(?:static\s+)?com\.opencrm\.(\w+)\.", code))
            if re.search(r"(?m)^\s*@RestController\b", code):
                controllers.append(file.stem)
                for repository in re.findall(r"\b(\w+Repository)\s+\w+\s*[,);=]", code):
                    direct.append([file.stem, repository])
            # Keep builders visible even when the client has no dedicated config class.
            for builder in re.finditer(r"\bRestClient\s*\.\s*builder\s*\(\s*\)([^;]*);", code):
                if path.startswith("services/") and not re.search(r"\.requestFactory\s*\(", builder[1]):
                    unbounded.append(file.name + ":" + str(code.count("\n", 0, builder.start()) + 1))
        row = dict(path=path, package=packages[0], libraries=dependencies,
                   imports=sorted(imports - set(packages)), repository_access=direct, unbounded=unbounded)
        if path.startswith("services/"):
            config = (module / "src/main/resources/application.yml").read_text()
            port = re.search(r"(?m)^server:\s*\n(?:^  [^\n]+\n)*?^  port:\s*(\d+)", config)
            if not port:
                raise ValueError(f"{name}: default server port unresolved")
            doc = json.loads((backend / "contracts" / (name + ".openapi.json")).read_text())
            row.update(port=int(port[1]), controllers=len(controllers),
                       operations=sum(len(verbs) for verbs in doc["paths"].values()),
                       dockerfile=(module / "Dockerfile").is_file())
        modules[name] = row
    return modules


def validate(modules):
    errors, ports, packages, visited = [], {}, {}, set()

    def visit(name, stack):
        if name in stack:
            errors.append("dependency cycle: " + " -> ".join(stack + [name]))
            return
        if name in visited:
            return
        visited.add(name)
        for dep in modules[name]["libraries"]:
            if dep not in modules:
                errors.append(f"{name}: unresolved module {dep}")
                continue
            if modules[dep]["path"].startswith("services/"):
                errors.append(f"{name}: forbidden service dependency {dep}")
            visit(dep, stack + [name])

    for name, row in modules.items():
        visit(name, [])
        package = row["package"]
        if package in packages:
            errors.append(f"{name}: package shared with {packages[package]}")
        packages[package] = name
        if "port" in row:
            port = row["port"]
            if port in ports:
                errors.append(f"{name}: port {port} already assigned to {ports[port]}")
            ports[port] = name
            if not row["controllers"] or not row["operations"]:
                errors.append(f"{name}: controller inventory is empty")
        allowed = {modules[dep]["package"] for dep in row["libraries"] if dep in modules}
        for foreign in set(row["imports"]) - allowed:
            errors.append(f"{name}: undeclared or foreign package com.opencrm.{foreign}")
        for controller, repository in row["repository_access"]:
            if (name, controller, repository) not in REVIEWED_READS:
                errors.append(f"{name}: {controller} uses {repository} directly")
        for client in row["unbounded"]:
            errors.append(f"{name}: unbounded RestClient in {client}")
    return errors


def verify_artifacts(root, modules):
    errors = []
    for name, row in modules.items():
        if "port" not in row:
            continue
        jars = list((root / "backend" / row["path"] / "target").glob(name + "-[0-9]*.jar"))
        if len(jars) != 1:
            errors.append(f"{name}: expected one runnable jar, found {len(jars)}")
            continue
        try:
            with ZipFile(jars[0]) as jar:
                manifest = jar.read("META-INF/MANIFEST.MF").decode().replace("\r\n ", "")
                start = re.search(r"(?m)^Start-Class: (\S+)", manifest)
                if (not start or not start[1].startswith("com.opencrm." + row["package"] + ".")
                        or "BOOT-INF/classes/" + start[1].replace(".", "/") + ".class" not in jar.namelist()):
                    errors.append(f"{name}: missing or foreign Start-Class")
                libs = [p.split("/")[-1] for p in jar.namelist() if p.startswith("BOOT-INF/lib/")]
                if not any(p.startswith("spring-boot-actuator-") for p in libs):
                    errors.append(f"{name}: no actuator in deployable jar")
                for other, spec in modules.items():
                    if "port" in spec and any(re.match(re.escape(other) + r"-\d", lib) for lib in libs):
                        errors.append(f"{name}: bundles service {other}")
        except (KeyError, BadZipFile) as error:
            errors.append(f"{name}: invalid package {error}")
    return errors


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--write", action="store_true", help="refresh reviewed service inventory")
    parser.add_argument("--packaged", action="store_true", help="inspect Spring Boot jars after verify")
    args = parser.parse_args()
    modules = inspect_reactor(ROOT)
    errors = validate(modules)
    if args.packaged:
        errors.extend(verify_artifacts(ROOT, modules))
    if errors:
        sys.exit("\n".join(errors))
    data = json.dumps(modules, indent=2, sort_keys=True) + "\n"
    if args.write:
        CATALOG.parent.mkdir(parents=True, exist_ok=True)
        CATALOG.write_text(data)
    elif CATALOG.read_text() != data:
        sys.exit("Reactor drift. Review changes and regenerate with architecture.py --write")
    print(f"Validated {len(modules)} modules, {sum('port' in r for r in modules.values())} services"
          + (" including packaged artifacts" if args.packaged else ""))


if __name__ == "__main__":
    main()
