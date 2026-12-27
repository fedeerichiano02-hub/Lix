extends Node3D
## Lix procedural humanoid generator for Godot 4.x. Runs entirely offline.
@export var character_height: float = 1.8
@export var body_color := Color(0.18, 0.48, 0.72)
@export var detail_color := Color(0.055, 0.09, 0.14)
@export var auto_animate := true
var skeleton: Skeleton3D
var phase := 0.0
var bone_ids := {}

func _ready() -> void:
    scale = Vector3.ONE * (character_height / 1.8)
    skeleton = Skeleton3D.new()
    skeleton.name = "Skeleton3D"
    add_child(skeleton)
    _create_rig()
    _create_body()
    set_meta("lix_generator", "procedural_humanoid_v1")

func _process(delta: float) -> void:
    if not auto_animate:
        return
    phase += delta * 2.2
    _rotate_bone("upper_arm.L", Vector3(0, 0, sin(phase) * 0.32))
    _rotate_bone("upper_arm.R", Vector3(0, 0, -sin(phase) * 0.32))
    _rotate_bone("thigh.L", Vector3(sin(phase) * 0.22, 0, 0))
    _rotate_bone("thigh.R", Vector3(-sin(phase) * 0.22, 0, 0))

func _create_rig() -> void:
    _bone("root", -1, Vector3.ZERO)
    _bone("pelvis", 0, Vector3(0, 0.92, 0))
    _bone("spine", 1, Vector3(0, 0.22, 0))
    _bone("chest", 2, Vector3(0, 0.22, 0))
    _bone("neck", 3, Vector3(0, 0.20, 0))
    _bone("head", 4, Vector3(0, 0.13, 0))
    _bone("upper_arm.L", 3, Vector3(-0.23, 0.12, 0))
    _bone("forearm.L", 6, Vector3(-0.27, -0.04, 0))
    _bone("upper_arm.R", 3, Vector3(0.23, 0.12, 0))
    _bone("forearm.R", 8, Vector3(0.27, -0.04, 0))
    _bone("thigh.L", 1, Vector3(-0.12, -0.08, 0))
    _bone("shin.L", 10, Vector3(0, -0.39, 0))
    _bone("thigh.R", 1, Vector3(0.12, -0.08, 0))
    _bone("shin.R", 12, Vector3(0, -0.39, 0))

func _bone(label: String, parent: int, offset: Vector3) -> void:
    var index := skeleton.add_bone(label)
    if parent >= 0:
        skeleton.set_bone_parent(index, parent)
    skeleton.set_bone_rest(index, Transform3D(Basis.IDENTITY, offset))
    bone_ids[label] = index

func _create_body() -> void:
    _capsule("Torso", Vector3(0, 1.20, 0), 0.23, 0.62, body_color)
    _capsule("Pelvis", Vector3(0, 0.88, 0), 0.19, 0.28, detail_color)
    _sphere("Head", Vector3(0, 1.72, 0), 0.145, body_color)
    _capsule("Neck", Vector3(0, 1.57, 0), 0.065, 0.15, detail_color)
    _capsule("Arm_L", Vector3(-0.31, 1.27, 0), 0.075, 0.43, body_color)
    _capsule("Arm_R", Vector3(0.31, 1.27, 0), 0.075, 0.43, body_color)
    _capsule("Forearm_L", Vector3(-0.39, 0.96, 0), 0.06, 0.36, body_color)
    _capsule("Forearm_R", Vector3(0.39, 0.96, 0), 0.06, 0.36, body_color)
    _capsule("Thigh_L", Vector3(-0.12, 0.64, 0), 0.105, 0.48, detail_color)
    _capsule("Thigh_R", Vector3(0.12, 0.64, 0), 0.105, 0.48, detail_color)
    _capsule("Shin_L", Vector3(-0.12, 0.27, 0), 0.075, 0.42, body_color)
    _capsule("Shin_R", Vector3(0.12, 0.27, 0), 0.075, 0.42, body_color)
    _box("Boot_L", Vector3(-0.12, 0.055, 0.075), Vector3(0.15, 0.11, 0.28), detail_color)
    _box("Boot_R", Vector3(0.12, 0.055, 0.075), Vector3(0.15, 0.11, 0.28), detail_color)

func _mat(color: Color) -> StandardMaterial3D:
    var material := StandardMaterial3D.new()
    material.albedo_color = color
    material.roughness = 0.72
    return material

func _capsule(label: String, at: Vector3, radius: float, height: float, color: Color) -> void:
    var instance := MeshInstance3D.new()
    instance.name = label
    var mesh := CapsuleMesh.new()
    mesh.radius = radius
    mesh.height = maxf(height, radius * 2.0)
    instance.mesh = mesh
    instance.position = at
    instance.material_override = _mat(color)
    add_child(instance)

func _sphere(label: String, at: Vector3, radius: float, color: Color) -> void:
    var instance := MeshInstance3D.new()
    instance.name = label
    var mesh := SphereMesh.new()
    mesh.radius = radius
    mesh.height = radius * 2.0
    instance.mesh = mesh
    instance.position = at
    instance.material_override = _mat(color)
    add_child(instance)

func _box(label: String, at: Vector3, dimensions: Vector3, color: Color) -> void:
    var instance := MeshInstance3D.new()
    instance.name = label
    var mesh := BoxMesh.new()
    mesh.size = dimensions
    instance.mesh = mesh
    instance.position = at
    instance.material_override = _mat(color)
    add_child(instance)

func _rotate_bone(label: String, euler: Vector3) -> void:
    if bone_ids.has(label):
        skeleton.set_bone_pose_rotation(bone_ids[label], Quaternion.from_euler(euler))
