//val age3: Int = 32

//val rockets:Short=434
import java.time.LocalTime
import java.time.LocalDate

val numberOfStudents:Int=8798


val pi:Float=3.111

2*4.8

val amount:Int=(3.5*3.5).toInt

Int.MaxValue
Int.MinValue

//256
//one byte=8bits
// 10000000
// 00000001
// 00000011
// 00000010

//val mybadbyte:Byte=-129

Byte.MaxValue
Byte.MinValue

//val notbyte:Byte=-128
Math.pow(2,16)

val bigInt: BigInt = BigInt("123456789012345678901234567890")
Short.MaxValue
Short.MinValue

Math.pow(2,16)

Math.pow(2,16)/2

Long.MaxValue
Long.MinValue
Math.pow(2,64)
Math.pow(2,64)/2
Float.MaxValue
Float.MinValue

Double.MaxValue
Double.MinValue

127
///age:Byte=90// 8bits

///20000000*8 bits= 160,000,000 bits= 160,000,000/8 bytes= 20,000,000 bytes= 20MB *30= 600MB = $600       
///age:Int=90 //32bits

///20000000*32 bits= 640,000,000 bits= 640,000,000/8 bytes= 80,000,000 bytes= 80MB *30= 2,400MB = $2,400

/// calculate the memory size of an object
Char.MaxValue
Char.MinValue

//8bits ==1 byte
java.lang.Integer.SIZE

java.lang.Byte.SIZE

java.lang.Short.SIZE

java.lang.Long.SIZE

java.lang.Float.SIZE

java.lang.Double.SIZE

java.lang.Character.SIZE

val isEmployed: Boolean = true
val nu:Null= null

enum ApplicationType{
  case Undergraduate
  case Masters
  case PHD
}

enum Color{
  case Green,Yello,Blue,Black
}

class Student5(name: String, age: Int,gender:String,color:Color){
  //def this(age:Int,gender:String)= Student("",age,gender)
}

// val stu = new Student("Peter", 20,"Male",Color.Black)

// val stu100 = new Student("Joan", 19,"Female",Color.Green)


val name=89


class Module(sy:List[String],exams:List[String],textBooks:List[String])

class Semester(modules:List[Module],start:LocalTime,end:LocalDate)

class AcademicYear(semesters:List[Semester],start:LocalTime,end:LocalDate)

class Lecturer(name:String,department:String,modules:List[Modules])

class Student(name:String,modules:List[Modules],age:Int,gender:String,program:String)

class University(academicYear:AcademicYear,lecturers: List[Lecturer])