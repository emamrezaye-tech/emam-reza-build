package ir.emamreza.records.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "case_records")
data class CaseRecord(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val fullName: String,
    val fatherName: String = "",
    val nationalId: String = "",
    val birthDate: String = "",
    val mobile: String = "",
    val relativesPhones: String = "",
    val homePhone: String = "",
    val homeAddress: String = "",
    val occupation: String = "",
    val workAddress: String = "",
    val education: String = "",
    val arrestDate: String = "",
    val arrestReason: String = "",
    val arrestLocation: String = "",
    val evidence: String = "",
    val vehicle: String = "",
    val capturingUnit: String = "",
    val facePhotoUri: String = "",
    val notes: String = "",
    val gender: String = "",
    val receivingOfficer: String = "",
    val arrestTime: String = "",
    val vehicleKind: String = "",
    val vehicleColor: String = "",
    val carPlateTwoDigits: String = "",
    val carPlateThreeDigits: String = "",
    val carPlateLetter: String = "",
    val carPlateIranCode: String = "",
    val motorcycleKind: String = "",
    val motorcycleColor: String = "",
    val motorcyclePlateIranCode: String = "",
    val motorcyclePlateNumber: String = "",
    val arrestTopics: String = "",
    val createdAt: Long = System.currentTimeMillis()
)
