package org.example.meetingbe.service.user;

import jakarta.mail.MessagingException;
import org.example.meetingbe.dto.*;
import org.example.meetingbe.model.Contact;
import org.example.meetingbe.model.Role;
import org.example.meetingbe.model.User;
import org.example.meetingbe.repository.IRoleRepo;
import jakarta.persistence.EntityNotFoundException;
import org.example.meetingbe.model.User;
import org.example.meetingbe.repository.IUserRepo;
import org.example.meetingbe.service.mailSender.MailRegister;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

@Service
public class UserService implements IUserService {
    @Autowired
    private IUserRepo userRepo;
    @Autowired
    private IRoleRepo roleRepo;
    @Autowired
    private MailRegister mailRegister;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Override
    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public void register(Register register) throws MessagingException {
        if (register.getPassword().getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72)
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST, "Mật khẩu quá dài.");
        Set<Role> role = roleRepo.findByRoleName("USER");
        User user = new User("local", false, register.getUserName(), passwordEncoder.encode(register.getPassword()),register.getEmail(), role, "https://scr.vn/wp-content/uploads/2020/07/Avatar-Facebook-trắng.jpg");
        userRepo.save(user);
        mailRegister.sendEmailRegister(register.getEmail(), register.getUserName());
    }

    @Override
    public Boolean exitsByUsername(String username) {
        return userRepo.existsByUserName(username);
    }

    @Override
    public Boolean exitsByEmail(String email) {
        return userRepo.existsByEmail(email);
    }

    @Override
    public Optional<User> findByEmail(String email) {
        return userRepo.findByEmail(email);
    }

    @Override
    public Page<User> getAllByStatusTrue(Pageable pageable) {
        Page<User> users = userRepo.getAllByStatusTrue(pageable);
        return users;
    }

    @Override
    public Page<User> getAllByStatusFalse(Pageable pageable) {
        Page<User> users = userRepo.getAllByStatusFalse(pageable);
        return users;
    }

    @Override
    public User getUserById(Long userId) {
        return userRepo.findById(userId).orElseThrow(() -> new EntityNotFoundException("User not found"));
    }

    @Override
    public User updateUser(Long id, UserDto updatedUser) {
        if (userRepo.existsById(id)) {
            User current = getUserById(id);
            User changed = dtoToObject(updatedUser);
            changed.setId(id);
            changed.setTokenVersion(current.getTokenVersion() +
                    (updatedUser.getPassword() == null || updatedUser.getPassword().isBlank() ? 0 : 1));
            changed.setPassword(updatedUser.getPassword() == null || updatedUser.getPassword().isBlank()
                    ? current.getPassword() : passwordEncoder.encode(updatedUser.getPassword()));
            return userRepo.save(changed);
        } else {
            throw new EntityNotFoundException("User with id " + id + " not found");
        }
    }

    @Override
    public User deleteUser(Long userId) {
        User user = userRepo.findById(userId).get();
        if (user == null){
            throw new EntityNotFoundException("User with id " + userId + " not found");
        }
        if (user.getStatus()){
            user.setStatus(false);
        }else {
            user.setStatus(true);
        }
        return userRepo.save(user);
    }

    @Override
    public Page<User> findBy(Pageable pageable) {
        Page<User> users = userRepo.findBy(pageable);
        return users;
    }


    @Override
    public long countTotalUsers(int year) {
        Long count =userRepo.countByYear(year);
        return count != null ? count : 0L;
    }

    @Override
    public long countVipUsers() {
        Long count = userRepo.countEffectiveVip(java.time.Instant.now());
        return count != null ? count : 0L;
    }

    @Override
    public List<User> getVipUsers() {
        return userRepo.effectiveVip(java.time.Instant.now());
    }

    @Override
    public List<User> getNormalUsers() {
        return userRepo.effectiveNormal(java.time.Instant.now());
    }
    public List<Integer> getAllYears() {
        return userRepo.findAllYears();
    }

    @Override
    public List<User> getAllByYear(int year) {
        return userRepo.getAllByYear(year);
    }
    public List<MonthlyUserCountDTO> getUserRegistrationsByYear(int year) {
        List<Object[]> resultList = userRepo.countRegistrationsByMonth(year);
        List<MonthlyUserCountDTO> monthlyCounts = new ArrayList<>();

        long[] counts = new long[13];

        for (Object[] row : resultList) {
            Integer month = (Integer) row[0];
            Long count = ((Number) row[1]).longValue();
            counts[month] = count;
        }

        for (int i = 1; i <= 12; i++) {
            monthlyCounts.add(new MonthlyUserCountDTO(i, counts[i]));
        }

        return monthlyCounts;
    }

    @Override
    public UserEditTO getByUsername(String username) {
        User user = userRepo.findByUserName(username);
        if (user == null) throw new EntityNotFoundException("User not found");
        UserEditTO userDto = new UserEditTO();
        userDto.setId(user.getId());
        userDto.setEmail(user.getEmail());
        userDto.setFirstName(user.getFirstName());
        userDto.setLastName(user.getLastName());
        userDto.setUserName(user.getUserName());
        userDto.setVip(user.getVip());
        userDto.setGender(user.getGender());
        userDto.setAvatar(user.getAvatar());
        userDto.setPhone(user.getPhone());
        userDto.setBirthday(user.getBirthday());
        userDto.setAddress(user.getAddress());
        return userDto;
    }

    @Override
    public Page<User> getByUN(String userName, Pageable pageable) {
        return userRepo.findByUserName(userName,pageable);
    }

    @Override
    @org.springframework.transaction.annotation.Transactional
    public User resetPassword(String password, String email) {
        User user = userRepo.findByEmail(email)
                .orElseThrow(() -> new EntityNotFoundException("User not found"));
        user.setPassword(passwordEncoder.encode(password));
        user.setTokenVersion(user.getTokenVersion() + 1);
        return userRepo.save(user);
    }

    @Override
    public User updateProfile(Long id,UserEditTO userEditTO) {
        if (userRepo.existsById(id)) {
            User user = userRepo.findById(id).get();
            if (userRepo.findByEmail(userEditTO.getEmail()).filter(other -> !other.getId().equals(id)).isPresent())
                throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT, "Email đã được sử dụng.");
            if ("google".equals(user.getProvider()) && !user.getEmail().equals(userEditTO.getEmail()))
                throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST, "Không đổi email đăng nhập Google qua hồ sơ.");
            user.setEmail(userEditTO.getEmail());
            user.setFirstName(userEditTO.getFirstName());
            user.setLastName(userEditTO.getLastName());
            // Identity, privileges and the database ID are not editable profile fields.
            user.setAvatar(userEditTO.getAvatar());
            user.setPhone(userEditTO.getPhone());
            user.setAddress(userEditTO.getAddress());
            user.setGender(userEditTO.getGender());
            user.setBirthday(userEditTO.getBirthday());
            return userRepo.save(user);
        } else {
            throw new EntityNotFoundException("User with id " + id + " not found");
        }
    }

    @Override
    public int updateUserVip(String userName) {
        return userRepo.updateUserVip(userName);
    }

    public User dtoToObject(UserDto dto){
        User user = new User();
        user.setId(dto.getId());
        user.setEmail(dto.getEmail());
        user.setPassword(dto.getPassword());
        user.setFirstName(dto.getFirstName());
        user.setLastName(dto.getLastName());
        user.setUserName(dto.getUserName());
        user.setVip(dto.getVip());
        user.setAvatar(dto.getAvatar());
        user.setCreateAt(dto.getCreateAt() != null ? dto.getCreateAt() : LocalDateTime.now());
        user.setRoles(dto.getRoleIds());
        return user;
    }

    public User userEditToObject(UserEditTO dto){
        User user = new User();
        user.setId(dto.getId());
        user.setEmail(dto.getEmail());
        user.setFirstName(dto.getFirstName());
        user.setLastName(dto.getLastName());
        user.setUserName(dto.getUserName());
        user.setVip(dto.getVip());
        user.setAvatar(dto.getAvatar());
        user.setPhone(dto.getPhone());
        user.setAddress(dto.getAddress());
        user.setGender(dto.getGender());
        user.setBirthday(dto.getBirthday());
        return user;
    }

}
