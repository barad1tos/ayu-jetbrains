"""Shared helper: extract dev.ayuislands.* class references from plugin.xml.

Used by verify-bytecode.py and verify-proguard-keeps.py. Kept as a single
module so both checks use the same class references. The `id` attribute
holds a stable identifier and can outlive a class with the same name.
"""

from __future__ import annotations

from pathlib import Path
from xml.etree import ElementTree

REPO_ROOT = Path(__file__).resolve().parent.parent
PLUGIN_XML = REPO_ROOT / "src" / "main" / "resources" / "META-INF" / "plugin.xml"


def extract_plugin_classes(path: Path = PLUGIN_XML) -> list[str]:
    """Return sorted class names referenced by the local plugin descriptor."""
    descriptor = ElementTree.parse(path).getroot()
    return sorted(
        {
            value
            for element in descriptor.iter()
            for attribute, value in element.attrib.items()
            if attribute != "id" and value.startswith("dev.ayuislands.")
        }
    )
