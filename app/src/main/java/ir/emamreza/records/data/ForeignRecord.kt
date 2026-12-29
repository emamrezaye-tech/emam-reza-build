package ir.emamreza.records.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "foreign_records")
data class ForeignRecord(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val fullName: String,
    val fatherName: String = "",
    val uniqueId: String = "",
    val foreignerNumber: String = "",
    val mobile: String = "",
    val relativesMobile: String = "",
    val phoneSerial1: String = "",
    val phoneSerial2: String = "",
    val residenceAddress: String = "",
    val occupation: String = "",
    val workAddress: String = "",
    val gender: String = "",
    val maritalStatus: String = "",
    val childrenCount: String = "",
    val legalStatus: String = "",
    val passportNumber: String = "",
    val serviceStatus: String = "",
    val amayeshCardNumber: String = "",
    val amayeshType: String = "",
    val familyStatus: String = "",
    val bankCards: String = "",
    val usedPhoneNumbers: String = "",
    val hostFullName: String = "",
    val hostFatherName: String = "",
    val hostNationalId: String = "",
    val hostAddress: String = "",
    val facePhotoUri: String = "",
    val createdAt: Long = System.currentTimeMillis()
)
