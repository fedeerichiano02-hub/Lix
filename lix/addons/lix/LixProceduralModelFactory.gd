@tool
extends Node3D
## Lix offline procedural character factory for Godot 4.x.
## Builds lightweight, editable primitive-based characters without network services.

@export_enum("civilian", "soldier", "infected", "robot") var character_type := "soldier"
@export var character_height := 1.8
@export var animate := true
@export var body_tint := Color(0.24, 0.42, 0.55)
@export var detail_tint := Color(0.07, 0.10, 0.14)

var phase := 0.0
var joints: Dictionary = {}
var materials: Dictionary = {}

func _ready() -> void:
    _build_character()

func _process(delta: float) -> void:
    if not animate:
        return
    phase += delta * 2.0
    _pose("left_arm", sin(phase) * 0.20)
    _pose("right_arm", -sin(phase) * 0.20)
    _pose("left_leg", -sin(phase) * 0.28)
    _pose("right_leg", sin(phase) * 0.28)

func _build_character() -> void:
    for child in get_children():
        child.queue_free()
    joints.clear()
    materials.clear()
    scale = Vector3.ONE * clampf(character_height / 1.8, 0.5, 2.5)

    var primary := body_tint
    var secondary := detail_tint
    var accent := Color(0.70, 0.12, 0.10)
    if character_type == "infected":
        primary = Color(0.30, 0.43, 0.25)
        secondary = Color(0.12, 0.17, 0.11)
        accent = Color(0.42, 0.04, 0.035)
    elif character_type == "robot":
        primary = Color(0.34, 0.42, 0.48)
        secondary = Color(0.08, 0.12, 0.16)
        accent = Color(0.08, 0.75, 0.95)

    _part("pelvis", Vector3(0, 0.91, 0), Vector3(0.34, 0.27, 0.22), secondary)
    _part("torso", Vector3(0, 1.25, 0), Vector3(0.48, 0.58, 0.27), primary)
    _part("head", Vector3(0, 1.72, 0), Vector3(0.29, 0.34, 0.29), primary)
    _part("neck", Vector3(0, 1.57, 0), Vector3(0.13, 0.15, 0.13), secondary)
    _part("left_arm", Vector3(-0.34, 1.40, 0), Vector3(0.15, 0.42, 0.16), primary, true)
    _part("right_arm", Vector3(0.34, 1.40, 0), Vector3(0.15, 0.42, 0.16), primary, true)
    _part("left_leg", Vector3(-0.13, 0.56, 0), Vector3(0.19, 0.55, 0.20), secondary, true)
    _part("right_leg", Vector3(0.13, 0.56, 0), Vector3(0.19, 0.55, 0.20), secondary, true)
    _part("left_boot", Vector3(-0.13, 0.12, 0.07), Vector3(0.20, 0.18, 0.32), detail_tint)
    _part("right_boot", Vector3(0.13, 0.12, 0.07), Vector3(0.20, 0.18, 0.32), detail_tint)

    if character_type == "soldier":
        _part("vest", Vector3(0, 1.27, -0.15), Vector3(0.42, 0.43, 0.12), secondary)
        for x in [-0.13, 0.0, 0.13]:
            _part("pouch", Vector3(x, 1.16, -0.225), Vector3(0.09, 0.12, 0.07), accent)
        _part("backpack", Vector3(0, 1.35, 0.20), Vector3(0.34, 0.40, 0.18), secondary)
        _part("helmet", Vector3(0, 1.88, 0), Vector3(0.34, 0.16, 0.32), secondary)
    elif character_type == "infected":
        _part("wound_chest", Vector3(0.10, 1.34, -0.145), Vector3(0.12, 0.17, 0.035), accent)
        _part("jaw", Vector3(0, 1.59, -0.12), Vector3(0.20, 0.08, 0.12), accent)
    elif character_type == "robot":
        _part("chest_core", Vector3(0, 1.31, -0.15), Vector3(0.16, 0.16, 0.05), accent)
        _part("visor", Vector3(0, 1.75, -0.14), Vector3(0.22, 0.07, 0.04), accent)

    set_meta("lix_generator", "procedural_character_factory_v1")
    set_meta("lix_character_type", character_type)

func _part(label: String, position: Vector3, dimensions: Vector3, tint: Color, pivoted := false) -> void:
    var parent: Node3D = self
    if pivoted:
        var pivot := Node3D.new()
        pivot.name = label + "_pivot"
        pivot.position = position
        add_child(pivot)
        joints[label] = pivot
        parent = pivot
        position = Vector3(0, -dimensions.y * 0.5, 0)

    var mesh_instance := MeshInstance3D.new()
    mesh_instance.name = label
    var mesh := BoxMesh.new()
    mesh.size = dimensions
    mesh_instance.mesh = mesh
    mesh_instance.position = position
    var material := StandardMaterial3D.new()
    material.albedo_color = tint
    material.roughness = 0.78
    mesh_instance.material_override = material
    parent.add_child(mesh_instance)

func _pose(label: String, angle: float) -> void:
    if joints.has(label):
        var joint: Node3D = joints[label]
        joint.rotation.x = angle
