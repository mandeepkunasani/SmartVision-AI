-- SmartVision+ database schema (MySQL 8)
-- You do NOT need to run this by hand: the server creates everything on first start.
-- It is here for reference and for setting up the database manually if you prefer.

CREATE DATABASE IF NOT EXISTS smartvisiondb CHARACTER SET utf8mb4;
USE smartvisiondb;

CREATE TABLE IF NOT EXISTS students (
  id          INT AUTO_INCREMENT PRIMARY KEY,
  name        VARCHAR(100) NOT NULL,
  reg_no      VARCHAR(50)  NOT NULL UNIQUE,
  department  VARCHAR(100) NULL,
  created_at  TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);

-- 128-number face embeddings (several samples per student), stored as comma-separated text
CREATE TABLE IF NOT EXISTS face_descriptors (
  id          INT AUTO_INCREMENT PRIMARY KEY,
  student_id  INT NOT NULL,
  descriptor  TEXT NOT NULL,
  created_at  TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  FOREIGN KEY (student_id) REFERENCES students(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS attendance (
  id            INT AUTO_INCREMENT PRIMARY KEY,
  student_name  VARCHAR(100) NOT NULL,
  student_id    VARCHAR(50)  NOT NULL,          -- register number
  status        VARCHAR(20)  NOT NULL DEFAULT 'Present',
  method        VARCHAR(20)  NOT NULL DEFAULT 'manual',   -- 'auto' = face recognition
  confidence    DOUBLE NULL,                    -- match score 0..1 for AI-marked rows
  time_stamp    TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS face_log (
  id                INT AUTO_INCREMENT PRIMARY KEY,
  face_count        INT NOT NULL,
  recognized_count  INT NOT NULL DEFAULT 0,
  logged_at         TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);
